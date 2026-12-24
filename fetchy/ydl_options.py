"""Shared yt-dlp options."""

from __future__ import annotations

from typing import Any

from . import cookies
from .config import NODE_EXE, USER_AGENT, YTDLP_CACHE_DIR

# The UA sent by yt-dlp for single-video info and downloads.
YTDLP_USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
)

# yt-dlp's own choice (it changes with each yt-dlp update) plus the embedded player,
# which often still answers when YouTube asks the others to log in.
def youtube_args() -> dict[str, Any]:
    return {"youtube": {"player_client": ["default", "web_embedded"]}}


def base_options() -> dict[str, Any]:
    options: dict[str, Any] = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "cachedir": str(YTDLP_CACHE_DIR),   # keeps YouTube's solved player code, so the next video starts faster
        "socket_timeout": 30,
        "retries": 3,
        "fragment_retries": 3,
        # Sites that send video in many small pieces (HLS/DASH): get 4 at a time, much faster.
        "concurrent_fragment_downloads": 4,
        "extractor_retries": 2,
        "nocheckcertificate": False,
        "http_headers": {"User-Agent": USER_AGENT},
        # YouTube needs a small JavaScript challenge solved before it shows the video formats.
        # The desktop app brings its own runtime (NODE_EXE); the solver is the yt-dlp-ejs package,
        # or yt-dlp's GitHub copy when the package does not fit this yt-dlp version.
        "js_runtimes": {"deno": {}, "node": {"path": NODE_EXE} if NODE_EXE else {}, "bun": {}, "quickjs": {}},
        "remote_components": {"ejs:github"},
    }
    options.update(cookies.ydl_options())
    return options


def single_video_options() -> dict[str, Any]:
    """Base options plus the YouTube client list and UA used for one video."""
    options = base_options()
    options.update({
        "extractor_args": youtube_args(),
        "http_headers": {"User-Agent": YTDLP_USER_AGENT},
    })
    return options
