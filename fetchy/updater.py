"""Update yt-dlp from inside the app ("Update tools" button)."""

from __future__ import annotations

import contextlib
import re
import shutil
import subprocess
import sys
import threading
from importlib import metadata
from pathlib import Path
from typing import Any

from . import engine
from .config import TOOLS_DIR, logger
from .errors import FriendlyError

_update_lock = threading.Lock()


def _update_message(before: str | None, after: str | None, backup: bool = False) -> str:
    if before == after:
        return f"Already up to date (yt-dlp {after})"
    return f"Updated yt-dlp to version {after}." + (" Old version kept as backup." if backup else "")


def _timeout_error() -> FriendlyError:
    return FriendlyError("The update took too long. Check your internet and try again.", 504, "update_timeout")


def _install(args: list[str]) -> subprocess.CompletedProcess[str]:
    return subprocess.run(
        [sys.executable, "-m", "pip", "install", "-U", "--disable-pip-version-check", *args],
        capture_output=True, text=True, timeout=300,
        creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0),
    )


def _solver_for(folder: Path) -> str | None:
    """The YouTube solver version that the yt-dlp in this folder asks for, like "yt-dlp-ejs==0.9.0"."""
    for dist in metadata.distributions(path=[str(folder)]):
        if (dist.metadata["Name"] or "").lower() == "yt-dlp":
            for need in dist.requires or []:
                found = re.match(r"yt-dlp-ejs==[\w.]+", need)
                if found:
                    return found[0]
    return None


def _update_desktop(before: str | None) -> dict[str, Any]:
    """Desktop app: install the new yt-dlp into the app data folder, keep a backup,
    and go back to the old version if anything fails. No admin rights needed."""
    assert TOOLS_DIR is not None
    new, current, backup = TOOLS_DIR / "new", TOOLS_DIR / "current", TOOLS_DIR / "backup"
    TOOLS_DIR.mkdir(parents=True, exist_ok=True)
    shutil.rmtree(new, ignore_errors=True)
    try:
        proc = _install(["--target", str(new), "yt-dlp"])
        solver = _solver_for(new) if proc.returncode == 0 else None
        if solver and _install(["--target", str(new), "--no-deps", solver]).returncode != 0:
            logger.warning("Could not install %s; yt-dlp will load its solver from GitHub", solver)
    except subprocess.TimeoutExpired:
        shutil.rmtree(new, ignore_errors=True)
        raise _timeout_error() from None
    if proc.returncode != 0:
        logger.warning("Tool update failed: %s", proc.stderr[-500:])
        shutil.rmtree(new, ignore_errors=True)
        raise FriendlyError("Couldn't update. No internet? Your old version still works.", 500, "update_failed")
    # Swap: current -> backup, new -> current.
    shutil.rmtree(backup, ignore_errors=True)
    if current.exists():
        current.rename(backup)
    new.rename(current)
    if str(current) not in sys.path:
        sys.path.insert(0, str(current))
    try:
        engine.reload_tools()
        after = engine.tool_version()
        if not after:
            raise RuntimeError("yt-dlp did not load")
    except Exception:
        logger.warning("New yt-dlp failed to load; going back to the old version", exc_info=True)
        shutil.rmtree(current, ignore_errors=True)
        if backup.exists():
            backup.rename(current)
        else:
            with contextlib.suppress(ValueError):
                sys.path.remove(str(current))
        with contextlib.suppress(Exception):
            engine.reload_tools()
        raise FriendlyError("The new version did not work, so the old one is back.", 500, "update_rolled_back") from None
    return {"message": _update_message(before, after, True), "yt_dlp": after}


def _update_with_pip(before: str | None) -> dict[str, Any]:
    try:
        proc = _install(["yt-dlp[default,curl-cffi]"])
    except subprocess.TimeoutExpired:
        raise _timeout_error() from None
    if proc.returncode != 0:
        logger.warning("Tool update failed: %s", proc.stderr[-500:])
        raise FriendlyError(
            "Couldn't update here (no internet or no permission). Try running: pip install -U yt-dlp",
            500,
            "update_failed",
        )
    engine.reload_tools()
    return {"message": _update_message(before, engine.tool_version()), "yt_dlp": engine.tool_version()}


def update_tools_sync() -> dict[str, Any]:
    if not _update_lock.acquire(blocking=False):
        raise FriendlyError("An update is already running. Please wait.", 409, "update_busy")
    try:
        before = engine.tool_version()
        return _update_desktop(before) if TOOLS_DIR else _update_with_pip(before)
    finally:
        _update_lock.release()
