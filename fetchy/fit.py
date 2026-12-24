"""Fit to size: make a finished video small enough for an app with a file limit (Discord, WhatsApp, e-mail)."""

from __future__ import annotations

import os
import re
import shutil
import subprocess
from collections.abc import Callable
from dataclasses import dataclass
from pathlib import Path

from .config import logger
from .errors import FriendlyError

LIMITS_MB = (10, 16, 25)
MIN_VIDEO_KBPS = 80   # below this the picture is only blocks
_TRIES = 3
_HEIGHTS = ((2500, 1080), (1200, 720), (600, 480), (220, 360))   # video kbps needed -> short side in pixels
_DURATION_RE = re.compile(r"Duration: (\d+):(\d\d):(\d\d(?:\.\d+)?)")


class Stopped(Exception):
    """The user cancelled while the file was being made smaller."""


@dataclass(frozen=True)
class Plan:
    video_kbps: int
    audio_kbps: int
    height: int


def plan(limit_mb: int, seconds: float) -> Plan:
    """Bitrates and picture size that fill the limit. Raises when the video is too long for it."""
    total = limit_mb * 8000 * 0.95 / seconds   # 5% is left for the container
    audio = 96 if total >= 500 else 64 if total >= 250 else 48
    video = int(total - audio)
    if video < MIN_VIDEO_KBPS:
        raise FriendlyError(
            f"This video is too long to fit in {limit_mb} MB. Pick a bigger limit or a shorter part.", 422, "too_long_to_fit",
        )
    height = next((h for kbps, h in _HEIGHTS if video >= kbps), 240)
    return Plan(min(video, 8000), audio, height)


def _ffmpeg() -> str:
    found = shutil.which("ffmpeg")
    if not found:
        raise FriendlyError("FFmpeg isn't installed or isn't on PATH, so the video can't be made smaller.", 500, "no_ffmpeg")
    return found


def _popen(args: list[str]) -> subprocess.Popen[str]:
    return subprocess.Popen(
        args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        text=True, encoding="utf-8", errors="replace", creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
    )


def read_seconds(path: Path) -> float:
    """Length of a media file, read by ffmpeg (ffprobe is not shipped with the app)."""
    with _popen([_ffmpeg(), "-hide_banner", "-i", str(path)]) as proc:
        text = proc.communicate(timeout=60)[0]
    found = _DURATION_RE.search(text)
    return int(found[1]) * 3600 + int(found[2]) * 60 + float(found[3]) if found else 0.0


def encode_args(source: Path, target: Path, p: Plan) -> list[str]:
    side = p.height   # the short side, so upright videos keep their detail
    scale = (f"scale=w='if(gt(iw,ih),-2,trunc(min({side},iw)/2)*2)':h='if(gt(iw,ih),trunc(min({side},ih)/2)*2,-2)'")
    return [
        "-hide_banner", "-loglevel", "error", "-y", "-i", str(source),
        "-map", "0:v:0", "-map", "0:a:0?", "-map", "0:s?", "-vf", scale, "-fpsmax", "30",
        "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p",
        "-b:v", f"{p.video_kbps}k", "-maxrate", f"{p.video_kbps * 3 // 2}k", "-bufsize", f"{p.video_kbps * 2}k",
        "-c:a", "aac", "-ac", "2", "-b:a", f"{p.audio_kbps}k", "-c:s", "mov_text",
        "-movflags", "+faststart", "-progress", "pipe:1", "-nostats", str(target),
    ]


def _encode(source: Path, target: Path, p: Plan, seconds: float,
            on_percent: Callable[[float], None], stopped: Callable[[], bool]) -> None:
    notes: list[str] = []
    with _popen([_ffmpeg(), *encode_args(source, target, p)]) as proc:
        assert proc.stdout is not None
        for line in proc.stdout:   # ffmpeg reports twice a second
            if stopped():
                proc.kill()
                raise Stopped()
            key, _, value = line.strip().partition("=")
            if key == "out_time_us" and value.isdigit():
                on_percent(min(99.0, int(value) / 1_000_000 / seconds * 100))
            elif " " in key:
                notes.append(line.strip())
    if proc.returncode:
        logger.warning("ffmpeg could not make %s smaller: %s", source.name, " | ".join(notes[-3:]))
        raise FriendlyError("The video was downloaded, but it couldn't be made smaller. Try again without a size limit.",
                            500, "fit_failed")


def shrink(source: Path, limit_mb: int, on_percent: Callable[[float], None], stopped: Callable[[], bool]) -> Path:
    """Return a file that is under the limit: the same one when it already is, or a smaller copy that replaces it."""
    limit = limit_mb * 1_000_000
    if source.stat().st_size <= limit:
        return source
    seconds = read_seconds(source)
    if seconds <= 0:
        raise FriendlyError("The length of this video couldn't be read, so it can't be made smaller.", 500, "fit_failed")
    p = plan(limit_mb, seconds)
    small = source.with_name(source.stem + ".fit.mp4")
    for _ in range(_TRIES):
        _encode(source, small, p, seconds, on_percent, stopped)
        size = small.stat().st_size
        if size <= limit:
            source.unlink()
            final = source.with_suffix(".mp4")
            os.replace(small, final)
            return final
        p = Plan(max(MIN_VIDEO_KBPS // 2, int(p.video_kbps * limit / size * 0.95)), p.audio_kbps, p.height)
    raise FriendlyError(f"This video couldn't be made smaller than {limit_mb} MB. Pick a bigger limit or a shorter part.",
                        422, "too_long_to_fit")
