"""Holds the loaded yt-dlp module, so it can be swapped after an update.

Always use `engine.yt_dlp` (not `import yt_dlp`) so code sees the new version.
"""

from __future__ import annotations

import importlib
import importlib.util
import re
import sys
from pathlib import Path

from .config import TOOLS_DIR


def _version_of(package: Path) -> tuple[int, ...]:
    try:
        found = re.search(r"__version__ = '([0-9.]+)'", (package / "version.py").read_text(encoding="utf-8"))
    except OSError:
        return ()
    return tuple(int(part) for part in found[1].split(".")) if found else ()


def _use_downloaded(folder: Path) -> bool:
    """False when the app's own yt-dlp is newer, for example right after installing a new Fetchy."""
    bundled = importlib.util.find_spec("yt_dlp")
    own = _version_of(Path(bundled.origin).parent) if bundled and bundled.origin else ()
    return folder.is_dir() and _version_of(folder / "yt_dlp") >= own


# Desktop app: use the downloaded yt-dlp unless the bundled one is newer.
if TOOLS_DIR and _use_downloaded(TOOLS_DIR / "current"):
    sys.path.insert(0, str(TOOLS_DIR / "current"))

import yt_dlp  # noqa: E402  (must come after the path change above)


def tool_version() -> str | None:
    return getattr(getattr(yt_dlp, "version", None), "__version__", None)


def reload_tools() -> None:
    """Load the freshly installed yt-dlp without a restart."""
    global yt_dlp
    for name in list(sys.modules):
        if name.split(".")[0] in ("yt_dlp", "yt_dlp_ejs"):
            del sys.modules[name]
    importlib.invalidate_caches()
    yt_dlp = importlib.import_module("yt_dlp")
