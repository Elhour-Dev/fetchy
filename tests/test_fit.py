"""Fit to size: a finished video is made small enough for Discord, WhatsApp or e-mail."""

import shutil
import subprocess
import time

import pytest
from fastapi.testclient import TestClient

import main
from fetchy import engine, fit, jobs, video
from fetchy.errors import FriendlyError

needs_ffmpeg = pytest.mark.skipif(not shutil.which("ffmpeg"), reason="ffmpeg is not installed")


@pytest.fixture
def client():
    with TestClient(main.app) as c:
        yield c


@pytest.fixture
def clip_file(tmp_path):
    """Six seconds of noisy picture with sound, about 8 MB."""
    path = tmp_path / "clip.mkv"
    subprocess.run([
        shutil.which("ffmpeg"), "-loglevel", "error", "-f", "lavfi", "-i", "testsrc2=s=640x360:r=30,noise=alls=60:allf=t",
        "-f", "lavfi", "-i", "sine", "-t", "6", "-c:v", "libx264", "-preset", "ultrafast", "-b:v", "11M", "-c:a", "aac", str(path),
    ], check=True)
    return path


@pytest.mark.parametrize("limit,seconds,height", [(10, 20, 1080), (10, 60, 480), (10, 120, 360), (16, 60, 720), (25, 60, 1080), (10, 500, 240)])
def test_plan_picks_a_size_that_fits(limit, seconds, height):
    p = fit.plan(limit, seconds)
    assert p.height == height
    assert (p.video_kbps + p.audio_kbps) * seconds / 8 <= limit * 1000


def test_plan_refuses_a_video_that_is_too_long():
    with pytest.raises(FriendlyError) as err:
        fit.plan(10, 3600)
    assert "too long to fit in 10 MB" in err.value.message


def test_clip_seconds():
    assert video.clip_seconds(300, None) == 300
    assert video.clip_seconds(300, (60.0, 120.0)) == 60
    assert video.clip_seconds(None, None) == 0


def test_small_file_is_left_alone(tmp_path):
    path = tmp_path / "small.webm"
    path.write_bytes(b"x" * 100)
    assert fit.shrink(path, 10, lambda _: None, lambda: False) == path


@needs_ffmpeg
def test_big_file_is_made_smaller(clip_file, monkeypatch):
    assert clip_file.stat().st_size > 2_000_000
    assert 5.9 < fit.read_seconds(clip_file) < 6.3
    seen = []
    small = fit.shrink(clip_file, 2, seen.append, lambda: False)
    assert small.name == "clip.mp4" and not clip_file.exists()
    assert small.stat().st_size <= 2_000_000
    assert 5.9 < fit.read_seconds(small) < 6.3
    assert seen and max(seen) <= 99


@needs_ffmpeg
def test_cancel_stops_the_work(clip_file):
    with pytest.raises(fit.Stopped):
        fit.shrink(clip_file, 2, lambda _: None, lambda: True)
    assert clip_file.exists()


def test_download_route_checks_the_size(client, monkeypatch):
    job = jobs.job_store.create(kind="video", url="https://example.com/v", state="ready")
    jobs.job_store.update(job.id, video={"title": "v", "duration": 3600, "formats": [{"key": "best"}, {"key": "audio"}]})
    started = {}
    monkeypatch.setattr("fetchy.web.routes_video.download_video_sync", lambda *a: started.update(args=a))
    ask = lambda **more: client.post("/api/video/download", json={"job_id": job.id, "quality": "best", **more})  # noqa: E731
    assert ask(fit_mb=7).json()["error"] == "invalid_size"
    assert ask(fit_mb=10).json()["error"] == "too_long_to_fit"
    assert jobs.job_store.get(job.id).state == "ready"
    assert ask(fit_mb=10, start="0:10", end="0:40").status_code == 200   # a short part fits
    time.sleep(0.2)
    assert started["args"][6] == 10
    jobs.job_store.update(job.id, state="ready")
    assert ask(fit_mb=10, quality="audio").status_code == 200            # audio has no size limit
    time.sleep(0.2)
    assert started["args"][6] is None


def test_download_uses_the_size_limit(tmp_path, monkeypatch):
    monkeypatch.setattr("fetchy.config.DOWNLOADS_DIR", tmp_path)
    seen = {}

    class FakeYDL:
        def __init__(self, opts):
            seen["sort"] = opts.get("format_sort")
            self.out = opts["outtmpl"].replace("%(ext)s", "webm")

        def __enter__(self):
            return self

        def __exit__(self, *exc):
            return False

        def extract_info(self, url, download):
            with open(self.out, "wb") as f:
                f.write(b"video")
            return {"title": "v"}

    def fake_shrink(source, limit_mb, on_percent, stopped):
        on_percent(50)
        seen["stage"] = dict(jobs.job_store.get(job.id).progress)
        return source.rename(source.with_suffix(".mp4"))

    monkeypatch.setattr(engine.yt_dlp, "YoutubeDL", FakeYDL)
    monkeypatch.setattr(fit, "shrink", fake_shrink)
    job = jobs.job_store.create(kind="video", url="https://example.com/v", state="downloading")
    jobs.job_store.update(job.id, video={"title": "v", "duration": 60, "formats": []})
    video.download_video_sync(job.id, "best", fit_mb=16)
    done = jobs.job_store.get(job.id)
    assert done.state == "complete" and done.download_name == "v.mp4"
    assert seen["sort"][0] == "res:720"
    assert seen["stage"]["stage"] == "fitting" and seen["stage"]["percent"] == 50
