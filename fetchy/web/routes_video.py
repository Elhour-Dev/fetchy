"""Routes: single video info, download, progress, cancel and the finished file."""

from __future__ import annotations

import asyncio
import mimetypes
import uuid
from datetime import timedelta
from pathlib import Path
from typing import Any
from urllib.parse import urlsplit

from fastapi import APIRouter, Depends, HTTPException
from fastapi.responses import FileResponse, Response
from pydantic import BaseModel, Field

from .. import config, fit
from ..config import AUDIO_KEYS, IMAGE_ACCEPT, IMAGE_EXTENSIONS, logger
from ..errors import FriendlyError, friendly_ytdlp_error, strip_ansi
from ..formats import BEST_ONLY_FORMATS, format_selector
from ..http_fetch import fetch_public_bytes, inspect_image_bytes
from ..jobs import Job, job_store
from ..playlist_zip import extract_playlist_info_sync
from ..ratelimit import rate_limit
from ..urls import ensure_public_url, unsupported_link
from ..utils import parse_clock, utc_now
from ..video import DOWNLOAD_POOL, clip_seconds, download_video_sync, extract_video_info_sync

router = APIRouter()


class UrlRequest(BaseModel):
    url: str = Field(min_length=1, max_length=4096)
    playlist: bool = False   # web version: whole playlist as one ZIP


class VideoDownloadRequest(BaseModel):
    job_id: str = Field(min_length=1, max_length=64)
    quality: str = Field(min_length=1, max_length=16)
    subs: str | None = Field(default=None, max_length=32)   # subtitle language to embed (video only)
    start: str | None = Field(default=None, max_length=16)  # download only a part: "1:20"
    end: str | None = Field(default=None, max_length=16)    # ... to "2:45" (empty = to the end)
    skip_sponsors: bool = False                              # YouTube: cut out sponsor segments (SponsorBlock)
    fit_mb: int | None = None                                # make the video smaller than this many MB


def get_job_or_404(job_id: str) -> Job:
    try:
        uuid.UUID(job_id)
    except (ValueError, AttributeError, TypeError):
        raise HTTPException(status_code=404, detail="That download link is invalid or has expired.") from None
    job = job_store.get(job_id)
    if not job:
        raise HTTPException(status_code=404, detail="That download link has expired or no longer exists.")
    return job


def _clip_range(start: str | None, end: str | None, duration: float | None) -> tuple[float, float] | None:
    """The part to download in seconds, or None for the whole video."""
    try:
        begin, finish = parse_clock(start), parse_clock(end)
    except ValueError:
        raise FriendlyError("Write times like 1:20 or 1:02:03.", 400, "bad_clip_time") from None
    if begin is None and finish is None:
        return None
    begin = begin or 0.0
    if finish is None:
        if not duration:
            raise FriendlyError("Add an end time: this video's length is not known.", 400, "bad_clip_time")
        finish = duration
    if duration and finish > duration + 1:
        raise FriendlyError("The end time is after the end of the video.", 400, "bad_clip_time")
    if finish - begin < 1:
        raise FriendlyError("The end time must be at least 1 second after the start time.", 400, "bad_clip_time")
    if begin == 0 and duration and finish >= duration:
        return None   # the whole video
    return (begin, finish)


def _offer_best_only(job: Job, url: str) -> None:
    """The video details could not be read. Keep the job so the user can still try a best-quality download
    (the client gets the job_id with the error). The title comes from the download itself."""
    job_store.update(
        job.id,
        state="ready",
        video={
            "title": "", "duration": None, "webpage_url": url, "uploader": "", "extractor": "",
            "has_thumbnail": False, "is_playlist": False, "formats": list(BEST_ONLY_FORMATS), "subtitles": [],
            "no_info": True,
        },
        expires_at=utc_now() + timedelta(seconds=config.DOWNLOAD_TTL_SECONDS),
    )


@router.post("/api/video/info", dependencies=[Depends(rate_limit("video-info", 30))])
async def video_info(payload: UrlRequest) -> dict[str, Any]:
    url = await ensure_public_url(payload.url)
    unsupported_link(url)
    if Path(urlsplit(url).path).suffix.lower() in IMAGE_EXTENSIONS:
        raise FriendlyError("Fetchy downloads videos only.", 422, "videos_only")
    job = job_store.create(kind="video", url=url, state="fetching_info")

    try:
        info = await asyncio.wait_for(
            asyncio.to_thread(extract_playlist_info_sync if payload.playlist else extract_video_info_sync, url),
            timeout=config.VIDEO_INFO_TIMEOUT_SECONDS,
        )
    except asyncio.TimeoutError:
        message = "That site took too long to return video details. Try again."
        job_store.fail(job.id, message)
        raise FriendlyError(message, 504, "timeout") from None
    except FriendlyError as exc:
        if exc.code == "no_formats" and not payload.playlist:
            _offer_best_only(job, url)
            raise FriendlyError(exc.message, exc.status_code, exc.code, detail=exc.detail, extra={"job_id": job.id}) from None
        job_store.fail(job.id, exc.message)
        raise
    except Exception as exc:
        message = friendly_ytdlp_error(exc)
        logger.info("Video info failed for %s: %s", url, message)
        extra = {}
        if not payload.playlist:
            _offer_best_only(job, url)
            extra = {"job_id": job.id}
        else:
            job_store.fail(job.id, message)
        raise FriendlyError(message, 422, "video_info_failed", detail=strip_ansi(str(exc)).strip()[:1500], extra=extra) from None

    video = {
        "title": info["title"],
        "duration": info["duration"],
        "webpage_url": info["webpage_url"],
        "uploader": info["uploader"],
        "extractor": info["extractor"],
        "has_thumbnail": bool(info["thumbnail_url"]),
        "is_playlist": bool(info.get("is_playlist")),
        "formats": info["formats"],
        "subtitles": info.get("subtitles", []),
    }
    job_store.update(
        job.id,
        state="ready",
        video=video,
        thumbnail_url=info["thumbnail_url"],
        raw_info=info.get("raw_info"),
        expires_at=utc_now() + timedelta(seconds=config.DOWNLOAD_TTL_SECONDS),
    )
    return {"job_id": job.id, "state": "ready", "video": video}


@router.post("/api/video/download", dependencies=[Depends(rate_limit("video-download", 30))])
async def video_download(payload: VideoDownloadRequest) -> dict[str, Any]:
    job = get_job_or_404(payload.job_id)
    if job.kind != "video":
        raise HTTPException(status_code=400, detail="That job isn't a video download.")
    if job.state == "downloading":
        raise HTTPException(status_code=409, detail="This download is already in progress.")
    if job.state != "ready" or not job.video:
        raise HTTPException(status_code=409, detail="This video is no longer ready. Fetch it again.")

    valid_keys = {option["key"] for option in job.video.get("formats", [])}
    if payload.quality not in valid_keys:
        raise FriendlyError("Choose one of the available quality options.", 400, "invalid_quality")
    # Only known keys or a plain pixel height pass, so no format string can be injected.
    format_selector(payload.quality)

    subs = (payload.subs or "").strip() or None
    sub_options = {item["code"]: item for item in job.video.get("subtitles", [])}
    if subs and (subs not in sub_options or payload.quality in AUDIO_KEYS):
        subs = None   # unknown language, or audio-only: nothing to embed
    clip = None if job.video.get("is_playlist") else _clip_range(payload.start, payload.end, job.video.get("duration"))
    fit_mb = None if payload.quality in AUDIO_KEYS or job.video.get("is_playlist") else payload.fit_mb
    if fit_mb is not None:
        if fit_mb not in fit.LIMITS_MB:
            raise FriendlyError("Choose one of the size limits.", 400, "invalid_size")
        seconds = clip_seconds(job.video.get("duration"), clip)
        if seconds:
            fit.plan(fit_mb, seconds)   # too long for this limit: say it before downloading
    job_store.update(
        job.id,
        state="downloading",
        error=None,
        expires_at=None,
        progress={
            "stage": "queued",   # becomes "starting" when a free download slot picks it up
            "percent": 0.0,
            "downloaded_bytes": 0,
            "total_bytes": None,
            "speed": None,
            "eta": None,
        },
    )
    subs_auto = bool(subs and sub_options[subs]["auto"])
    asyncio.get_running_loop().run_in_executor(
        DOWNLOAD_POOL, download_video_sync, job.id, payload.quality, subs, subs_auto, clip, payload.skip_sponsors, fit_mb,
    )
    return {"job_id": job.id, "state": "downloading"}


@router.post("/api/video/{job_id}/cancel")
async def video_cancel(job_id: str) -> dict[str, Any]:
    """Stop one download. Other downloads go on."""
    job = get_job_or_404(job_id)
    if job.kind != "video":
        raise HTTPException(status_code=400, detail="That job isn't a video download.")
    job_store.cancel(job_id)
    return job_store.status(job_id) or {"job_id": job_id, "state": "cancelled"}


@router.get("/api/video/{job_id}/thumbnail")
async def video_thumbnail(job_id: str) -> Response:
    job = get_job_or_404(job_id)
    if job.kind != "video" or not job.thumbnail_url:
        raise HTTPException(status_code=404, detail="No thumbnail is available for this video.")
    data, _, _ = await fetch_public_bytes(
        job.thumbnail_url, max_bytes=config.MAX_PREVIEW_BYTES, accept=IMAGE_ACCEPT, timeout=20.0,
    )
    _, mime = inspect_image_bytes(data)
    return Response(
        content=data,
        media_type=mime,
        headers={"Cache-Control": "private, max-age=900", "X-Content-Type-Options": "nosniff"},
    )


@router.get("/api/jobs/{job_id}")
async def job_status(job_id: str) -> dict[str, Any]:
    get_job_or_404(job_id)
    status = job_store.status(job_id)
    if not status:
        raise HTTPException(status_code=404, detail="That download link has expired.")
    return status


@router.get("/api/download/{job_id}")
async def download_file(job_id: str) -> FileResponse:
    job = get_job_or_404(job_id)
    if job.state != "complete" or not job.file_path:
        raise HTTPException(status_code=409, detail="This file isn't ready yet.")
    path = job.file_path.resolve()
    try:
        path.relative_to(config.DOWNLOADS_DIR.resolve())
    except ValueError:
        raise HTTPException(status_code=404, detail="File not found.") from None
    if not path.is_file():
        raise HTTPException(status_code=404, detail="This file has expired or was removed.")
    media_type = mimetypes.guess_type(path.name)[0] or "application/octet-stream"
    return FileResponse(
        path,
        media_type=media_type,
        filename=job.download_name or path.name,
        headers={"Cache-Control": "private, no-store"},
    )
