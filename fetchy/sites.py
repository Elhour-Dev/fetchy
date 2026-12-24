"""Reads a video's details without a login: asks yt-dlp first, then tries another public way for sites that refuse it."""

from __future__ import annotations

import html
import importlib
import json
import re
from typing import Any
from urllib.parse import urlsplit

from . import engine
from .config import logger
from .utils import coerce_float, coerce_int

_VIMEO_RE = re.compile(r"/(?:channels/[\w-]+/|groups/[\w-]+/videos/)?(\d{6,})(?:/([0-9a-f]{6,}))?/?")
_REDDIT_POST_RE = re.compile(r"(?:/r/(\w+))?/comments/(\w+)")
_REFUSED_RE = re.compile(r"403|impersonat|cloudflare", re.I)


def _browser() -> Any:
    """yt-dlp's "look like Chrome" target. It needs the curl_cffi package."""
    module = importlib.import_module(engine.yt_dlp.__name__ + ".networking.impersonate")
    return module.ImpersonateTarget.from_str("chrome")


def _page(ydl: Any, url: str) -> tuple[str, str]:
    """A public page as Chrome sees it: (final address, text)."""
    request = importlib.import_module(engine.yt_dlp.__name__ + ".networking").Request
    with ydl.urlopen(request(url, extensions={"impersonate": _browser()})) as response:
        return response.url, response.read(4_000_000).decode("utf-8", "replace")


def _on(host: str, site: str) -> bool:
    return host == site or host.endswith("." + site)


def read_reddit_embed(page: str) -> dict[str, Any] | None:
    """Title, stream address and ready-made MP4 files from Reddit's public embed page. None: no video in the post."""
    player = re.search(r"<shreddit-player\b[^>]*>", page)
    stream = re.search(r'\ssrc="([^"]+)"', player[0]) if player else None
    packed = re.search(r'packaged-media-json="([^"]+)"', page)
    files: list[dict[str, Any]] = []
    duration = None
    if packed:
        try:
            mp4s = json.loads(html.unescape(packed[1])).get("playbackMp4s") or {}
        except ValueError:
            mp4s = {}
        duration = coerce_float(mp4s.get("duration"))
        for item in mp4s.get("permutations") or []:
            source = item.get("source") or {}
            size = source.get("dimensions") or {}
            if str(source.get("url") or "").startswith("https://"):
                height = coerce_int(size.get("height"))
                files.append({
                    "format_id": f"mp4-{height or len(files)}", "url": source["url"], "ext": "mp4",
                    "height": height, "width": coerce_int(size.get("width")), "vcodec": "h264", "acodec": "aac",
                    "tbr": (coerce_float(source.get("bitrateBps")) or 0) / 1000 or None,
                })
    if not stream and not files:
        return None
    title = re.search(r"<h1[^>]*>(.*?)</h1>", page, re.S)
    name = html.unescape(re.sub(r"(?:<[^>]+>|\s)+", " ", title[1])).strip() if title else ""
    return {"title": name, "stream": html.unescape(stream[1]) if stream else None, "files": files, "duration": duration}


def _reddit(ydl: Any, url: str, download: bool) -> dict[str, Any] | None:
    post = _REDDIT_POST_RE.search(url)
    if not post:   # share links (/s/...), redd.it and v.redd.it lead to the post
        final, _ = _page(ydl, url)
        post = _REDDIT_POST_RE.search(final)
        if not post:
            return None
    sub, post_id = post[1], post[2]
    embed = "https://embed.reddit.com/r/{}/comments/" + post_id + "/"
    if not sub:   # short links don't name the community, and only its own address shows the player
        _, page = _page(ydl, embed.format("all"))
        named = re.search(r'/r/(\w+)/comments/' + post_id, page) or re.search(r'/r/(\w+)/', page)
        if not named:
            return None
        sub = named[1]
    _, page = _page(ydl, embed.format(sub))
    found = read_reddit_embed(page)
    if not found:
        return None
    formats, subtitles = list(found["files"]), {}
    if found["stream"]:
        reader = ydl.get_info_extractor("Generic")
        streams, subtitles = reader._extract_m3u8_formats_and_subtitles(
            found["stream"], post_id, "mp4", m3u8_id="hls", fatal=False)
        formats += streams
    return ydl.process_ie_result({
        "id": post_id, "title": found["title"] or f"Reddit {post_id}", "duration": found["duration"],
        "formats": formats, "subtitles": subtitles, "uploader": f"r/{sub}",
        "extractor": "reddit", "extractor_key": "Reddit", "webpage_url": url, "original_url": url,
    }, download=download)


def _vimeo(ydl: Any, url: str, download: bool) -> dict[str, Any] | None:
    video = _VIMEO_RE.fullmatch(urlsplit(url).path)   # not showcases, albums or events: their number is no video
    if not video:
        return None
    in_query = re.search(r"(?:^|&)h=([0-9a-f]+)", urlsplit(url).query)
    key = video[2] or (in_query[1] if in_query else "")   # unlisted videos
    player = f"https://player.vimeo.com/video/{video[1]}" + (f"?h={key}" if key else "")
    link = engine.yt_dlp.utils.smuggle_url(player, {"referer": "https://vimeo.com/"})
    return ydl.extract_info(link, download=download)


def _as_browser(ydl: Any, url: str, download: bool) -> dict[str, Any] | None:
    # Our own headers would give away that this is not Chrome.
    params = {k: v for k, v in ydl.params.items() if k != "http_headers"}
    with engine.yt_dlp.YoutubeDL({**params, "impersonate": _browser()}) as browser:
        return browser.extract_info(url, download=download)


def _other_way(url: str, error: str) -> Any:
    host = (urlsplit(url).hostname or "").lower()
    if _on(host, "reddit.com") or _on(host, "redd.it"):
        return _reddit
    if _on(host, "vimeo.com"):
        return _vimeo
    return _as_browser if _REFUSED_RE.search(error) else None


def extract(ydl: Any, url: str, download: bool = False) -> Any:
    """Like yt-dlp's extract_info, with a second public way when the site asks for a login or refuses."""
    try:
        return ydl.extract_info(url, download=download)
    except engine.yt_dlp.utils.DownloadError as exc:
        cause = (getattr(exc, "exc_info", None) or (None, None))[1]
        if isinstance(cause, engine.yt_dlp.utils.PostProcessingError):
            raise   # the video came down; only an extra failed
        other = _other_way(url, str(exc))
        if other is None:
            raise
        try:
            info = other(ydl, url, download)
        except (engine.yt_dlp.utils.YoutubeDLError, OSError, ValueError) as second:
            logger.info("Second way failed too: %s", str(second)[:200])
            if "drm protected" in str(second).lower():
                raise   # it was reached, and it is copy-protected: a login would not help
            info = None
        if not isinstance(info, dict):
            raise   # the first error says more
        return info
