# Third-party notices

The Fetchy apps bundle these programs. They keep their own licenses.

## FFmpeg (GPL v3)

- Program: `ffmpeg.exe`, version 9.0.2 "full build" from gyan.dev
- Copyright (c) 2000-2026 the FFmpeg developers
- License: **GNU General Public License v3 or later** (this build uses `--enable-gpl --enable-version3`)
- Full license text: https://www.gnu.org/licenses/gpl-3.0.txt
- Project and source code: https://ffmpeg.org/download.html
- Build used: https://www.gyan.dev/ffmpeg/builds/ (source and build details are linked there)

Fetchy runs `ffmpeg.exe` as a separate program. It does not link to it.
You may replace `ffmpeg.exe` in the `resources/ffmpeg` folder of the install with your own build.

## yt-dlp (The Unlicense)

- Project: https://github.com/yt-dlp/yt-dlp
- License: The Unlicense (public domain). Text: https://unlicense.org/
- The version in the app can be updated with the "Update tools" button.
- `yt-dlp-ejs` (Windows app): The Unlicense, with parts under MIT and ISC - https://github.com/yt-dlp/ejs

## Readex Pro font (SIL Open Font License 1.1)

- Project: https://github.com/ThomasJockin/readexpro
- The full license is next to the font: `static/readex-pro-OFL.txt` (Windows app) and `assets/readex-pro-OFL.txt` (Android app)
- The web version of the font file holds only the characters Fetchy needs.

## Android app

- youtubedl-android (with its Python and FFmpeg builds) - GNU General Public License v3 - https://github.com/yausername/youtubedl-android

## Other parts of the Windows app

- Python 3.12 (embeddable) - PSF License - https://docs.python.org/3/license.html
- FastAPI, Starlette, Uvicorn, HTTPX, Pydantic, Pillow, and their dependencies - MIT/BSD/HPND-style licenses (each package keeps its license file in `resources/pylib`)
- curl_cffi (with curl-impersonate) and Brotli - MIT License - https://github.com/lexiforest/curl_cffi
- Electron and Chromium - MIT and other open-source licenses - https://github.com/electron/electron

Fetchy itself is not affiliated with any of these projects.
