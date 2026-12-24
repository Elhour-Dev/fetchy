"""Second ways to read a video when a site asks for a login or refuses."""

import html
import json

import pytest

from fetchy import engine, sites, ydl_options
from fetchy.errors import TIKTOK_REGION, friendly_ytdlp_error

DownloadError = engine.yt_dlp.utils.DownloadError
PACKED = {"playbackMp4s": {"duration": 12, "permutations": [
    {"source": {"url": "https://packaged-media.redd.it/a.mp4?m=1&v=2", "bitrateBps": 500000,
                "dimensions": {"height": 480, "width": 270}}},
    {"source": {"url": "file:///etc/passwd", "dimensions": {"height": 720}}},
]}}
EMBED = (
    '<h1 class="line-clamp-3 x">\n A &amp; <b>B</b> </h1>'
    '<shreddit-player poster="p" src="https://v.redd.it/x/HLSPlaylist.m3u8?a=1&amp;b=2" '
    f'packaged-media-json="{html.escape(json.dumps(PACKED))}"></shreddit-player>'
)


class FakeYDL:
    """Fails for every address that is not in `works`."""

    def __init__(self, works=(), error="ERROR: blocked"):
        self.works, self.error, self.asked, self.params = works, error, [], {"quiet": True}

    def extract_info(self, url, download=False):
        self.asked.append(url)
        if url in self.works:
            return {"id": "1", "url": url, "download": download}
        raise DownloadError(self.error)


def test_reddit_embed_page_is_read():
    found = sites.read_reddit_embed(EMBED)
    assert found["title"] == "A & B"
    assert found["stream"] == "https://v.redd.it/x/HLSPlaylist.m3u8?a=1&b=2"
    assert [f["height"] for f in found["files"]] == [480]   # only https files
    assert found["files"][0]["url"].endswith("?m=1&v=2")
    assert found["duration"] == 12


def test_reddit_embed_without_video():
    assert sites.read_reddit_embed("<h1>Just text</h1>") is None


def test_working_link_asks_once():
    ydl = FakeYDL(works=("https://example.com/v",))
    assert sites.extract(ydl, "https://example.com/v", download=True)["download"] is True
    assert ydl.asked == ["https://example.com/v"]


@pytest.mark.parametrize("link,player", [
    ("https://vimeo.com/76979871", "https://player.vimeo.com/video/76979871"),
    ("https://vimeo.com/76979871/abcdef1234", "https://player.vimeo.com/video/76979871?h=abcdef1234"),
    ("https://vimeo.com/76979871/0123456789", "https://player.vimeo.com/video/76979871?h=0123456789"),
    ("https://vimeo.com/76979871?h=abcdef1234", "https://player.vimeo.com/video/76979871?h=abcdef1234"),
    ("https://vimeo.com/groups/some-group/videos/76979871", "https://player.vimeo.com/video/76979871"),
])
def test_vimeo_uses_the_public_player(link, player):
    smuggled = engine.yt_dlp.utils.smuggle_url(player, {"referer": "https://vimeo.com/"})
    ydl = FakeYDL(works=(smuggled,))
    assert sites.extract(ydl, link)["url"] == smuggled


@pytest.mark.parametrize("path", ["showcase/7654321", "album/7654321", "event/1234567", "groups/1234567"])
def test_vimeo_lists_are_not_taken_for_a_video(path):
    ydl = FakeYDL()
    with pytest.raises(DownloadError):
        sites.extract(ydl, f"https://vimeo.com/{path}")
    assert len(ydl.asked) == 1


def test_first_error_is_kept_when_the_second_way_fails():
    ydl = FakeYDL(error="ERROR: log in please")
    with pytest.raises(DownloadError, match="log in please"):
        sites.extract(ydl, "https://vimeo.com/76979871")
    assert len(ydl.asked) == 2


def test_copy_protection_is_said_plainly():
    class Protected(FakeYDL):
        def extract_info(self, url, download=False):
            raise DownloadError("ERROR: log in" if url == "https://vimeo.com/76979871" else "ERROR: This format is DRM protected; x")

    with pytest.raises(DownloadError) as caught:
        sites.extract(Protected(), "https://vimeo.com/76979871", download=True)
    assert "copy-protected" in friendly_ytdlp_error(caught.value)


def test_updater_reads_the_matching_solver_version(tmp_path):
    from fetchy.updater import _solver_for

    assert _solver_for(tmp_path) is None
    folder = tmp_path / "yt_dlp-2027.1.1.dist-info"
    folder.mkdir()
    (folder / "METADATA").write_text(
        "Metadata-Version: 2.1\nName: yt-dlp\nVersion: 2027.1.1\nRequires-Dist: brotli; extra == 'default'\n"
        "Requires-Dist: yt-dlp-ejs==0.10.1; extra == 'default'\n", encoding="utf-8")
    assert _solver_for(tmp_path) == "yt-dlp-ejs==0.10.1"


def test_other_errors_are_not_retried():
    ydl = FakeYDL(error="ERROR: Video unavailable")
    with pytest.raises(DownloadError):
        sites.extract(ydl, "https://example.com/v")
    assert len(ydl.asked) == 1


def test_refused_link_is_asked_again_as_a_browser(monkeypatch):
    made = []

    class Browser(FakeYDL):
        def __init__(self, params):
            super().__init__(works=("https://rumble.com/v1",))
            made.append(params)

        def __enter__(self):
            return self

        def __exit__(self, *_):
            return False

    monkeypatch.setattr(engine.yt_dlp, "YoutubeDL", Browser)
    monkeypatch.setattr(sites, "_browser", lambda: "chrome")
    ydl = FakeYDL(error="ERROR: HTTP Error 403: Forbidden")
    assert sites.extract(ydl, "https://rumble.com/v1")["id"] == "1"
    assert made == [{"quiet": True, "impersonate": "chrome"}]


def test_failed_extra_step_does_not_download_again():
    cause = engine.yt_dlp.utils.PostProcessingError("ffmpeg 403")
    error = DownloadError("ERROR: 403", (type(cause), cause, None))

    class Fails(FakeYDL):
        def extract_info(self, url, download=False):
            self.asked.append(url)
            raise error

    ydl = Fails()
    with pytest.raises(DownloadError):
        sites.extract(ydl, "https://example.com/v", download=True)
    assert len(ydl.asked) == 1


@pytest.mark.parametrize("node,expected", [("C:/Fetchy.exe", {"path": "C:/Fetchy.exe"}), ("", {})])
def test_desktop_runtime_is_used(monkeypatch, node, expected):
    monkeypatch.setattr(ydl_options, "NODE_EXE", node)
    assert ydl_options.base_options()["js_runtimes"]["node"] == expected


@pytest.mark.parametrize("message", [
    "ERROR: [TikTok] 123: Unexpected response from webpage request; please report this issue",
    "ERROR: Unsupported URL: https://www.tiktok.com/hk/about",
])
def test_tiktok_region_block_is_explained(message):
    assert friendly_ytdlp_error(DownloadError(message)) == TIKTOK_REGION
