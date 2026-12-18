<p align="center">
  <img src="images/logo.svg" alt="AmicoScript Logo" width="64" />
</p>

# <p align="center">AmicoScript</p>

<p align="center"><strong>AmicoScript local audio transcription tool.</strong></p>

<p align="center">
  <img src="https://img.shields.io/github/downloads/seamoce/AmicoScript/total?style=flat-square" alt="Downloads" />
  <img src="https://img.shields.io/github/stars/seamoce/AmicoScript?style=flat-square" alt="Stars" />
  <img src="https://img.shields.io/github/v/release/seamoce/AmicoScript?style=flat-square" alt="Latest Release" />
  <img src="https://img.shields.io/github/license/seamoce/AmicoScript?style=flat-square" alt="License" />
  <img src="https://img.shields.io/badge/python-3.10%2B-blue?style=flat-square" alt="Python 3.10+" />
  <a href="https://docs.astral.sh/uv/getting-started/installation/"><img src="https://img.shields.io/badge/install-uv%20tool%20install%20amicoscript-2961c5?style=flat-square" alt="Install with uv" /></a>
</p>

<p align="center">
  🌐 <strong><a href="https://seamoce.github.io/AmicoScript/">Website</a></strong> · ⭐ <strong><a href="https://github.com/seamoce/AmicoScript">Star if useful</a></strong> · 💬 <strong><a href="https://t.me/amicoscript">Telegram @amicoscript</a></strong> · 📊 <strong><a href="BENCHMARKS.md">Benchmarks</a></strong> · 🐛 <strong><a href="https://github.com/seamoce/AmicoScript/issues">Issues welcome</a></strong>
</p>

**AmicoScript** is a privacy-focused, local-first transcription tool built on OpenAI's Whisper models, plus NVIDIA's Parakeet on Apple Silicon Macs. It allows you to transform audio recordings into structured, searchable transcripts without your data ever leaving your repository or machine. Whether you need speaker identification (diarization), translation, or simple subtitles, AmicoScript provides a fast, free, and secure alternative to cloud services.

![AmicoScript Demo](images/amicoscript-demo.gif)

> **New in 2.0:** a calmer, redesigned interface. Click any line to play it, the
> player stays in view, translate into any language, and breadcrumbs show where
> you are. See the [changelog](CHANGELOG.md).

AmicoScript is perfect for journalists, researchers, students, or anyone who wants control over their audio data and transcripts. It supports batch processing, multiple export formats, and optional AI analysis features — all running locally on your hardware.

> 🚀 **Get started in 10 seconds**
>
> ```bash
> uv tool install amicoscript && amicoscript
> ```
>
> `uv` handles Python for you — no system install needed. ([Get uv](https://docs.astral.sh/uv/getting-started/installation/) · [Docker & other ways](#-quick-start))

## ✨ Why AmicoScript

Most transcription tools:

- require uploading your audio to the cloud
- cost money or have limits
- don’t give you control over your data

AmicoScript keeps everything local.

→ Your audio never leaves your machine.

---

## 📊 How it compares

| Feature | AmicoScript | Buzz | WhisperX | Whisper WebUI | Insanely Fast Whisper |
|---------|:-----------:|:----:|:--------:|:-------------:|:--------------------:|
| Local-only (no cloud) | ✅ | ✅ | ✅ | ✅ | ✅ |
| Speaker diarization | ✅ | ✅ | ✅ | ✅ | ✅ |
| **Local LLM integration** (Ollama, LM Studio, Unsloth, …) | ✅ | ❌ | ❌ | ❌ | ❌ |
| URL import (7 platforms) | ✅ | YouTube only | ❌ | YouTube only | ❌ |
| Batch processing | ✅ | ✅ | ❌ | ✅ | ✅ |
| Desktop app (no Python needed) | ✅ | ✅ | ❌ | ❌ | ❌ |
| Docker support | ✅ | ❌ | ❌ | ✅ | ❌ |
| Web UI | ✅ | ❌ | ❌ | ✅ | ❌ |
| **Library backup / import** | ✅ | ❌ | ❌ | ❌ | ❌ |

*Comparison based on official READMEs as of April 2026. See something wrong? [Open a PR](https://github.com/seamoce/AmicoScript/pulls).*

---

## 🚀 Features

- 🎧 Transcribe audio and video (MP3, WAV, M4A, OGG, FLAC, OPUS, MP4, MOV, MKV)
- 🎙️ Record directly from your microphone (with pause support)
- 📞 Auto-record meetings (Windows, macOS, Linux — beta) — detects Teams/Zoom/Meet/WhatsApp calls and transcribes them automatically
- 🔗 Import directly from video URLs (YouTube, TikTok, Instagram, Facebook, X, Vimeo, Twitch)
- 📚 Batch process multiple files at once
- 🧠 Whisper models (tiny → large-v3)
- ⚡ Parakeet on Apple Silicon — runs on the Mac's GPU, about 4× faster than
  Whisper small in our tests; 25 European languages, detected automatically
  (built into the Mac app; an optional extra with `uv`, see [Quick Start](#-quick-start))
- 🗑️ See your downloaded models in Settings and delete the ones you no longer use
- 🤖 AI analysis (summary, action items, translation, custom prompts) — long
  recordings are summarised in parts and merged, never silently truncated
- ✨ Optional automatic summary when a captured meeting ends
- 🧠 LLM integration: pick Ollama, LM Studio, Unsloth Studio, llama.cpp, vLLM,
  Jan or LocalAI from a list — or let AmicoScript find the one already running.
  OpenRouter and other hosted providers are supported too, behind an explicit opt-in
- 🗣️ Speaker diarization (who said what)
- 🌍 Translate a transcript into any language with your AI model, shown under
  each line, or translate single lines into English with Whisper (no AI model needed)
- 🔍 Command palette (`Ctrl`/`⌘` + `K`) — one box that searches transcripts,
  LLM summaries, names, tags and folders at once, and runs any command in the
  app. A recording appears once, labelled with where it matched
- 💬 Ask your library — a question answered from every transcript at once, with
  citations that open the recording at the second it was said. Works on keyword
  search out of the box; name an embedding model and it searches by meaning
- 🗂️ Organize with folders and tags
- ✨ Smart tagging — the LLM reads a transcript and proposes tags, reusing the
  ones your library already has. Nothing is applied until you click it
- 🏷️ Automatic platform tags for URL imports (for example: youtube, tiktok, instagram)
- 📦 Bulk operations: move to folder, assign/remove tags, export, delete selected recordings
- 🖱️ Multi-select with checkboxes, Ctrl+click (toggle), or Shift+click (range select)
- ✏️ Edit individual segments
- 📤 Export to JSON, SRT, WebVTT, TXT, Markdown, CSV — Markdown carries YAML
  frontmatter (date, duration, speakers, tags, folder, model), so a transcript
  dropped into Obsidian, Hugo or Jekyll arrives with its properties filled in
- 💾 Export/import your whole library as one file — backup, or move between machines
- 🔐 Password protection for network access (local use stays password-free)
- ⌨️ Keyboard shortcuts for fast navigation
- 🚀 For Mac, Windows, Docker, or local Python

---

## 📱 iPhone app (beta)

<p align="center"><img src="images/amicoscript-iphone.gif" width="300" alt="AmicoScript for iPhone: record a note, transcribe it, play a line, summarise, export and search" /></p>

A native app for iOS 18 and later that records and transcribes on the phone itself.
The speech model downloads once; after that it works offline, with no account or server.

- Record, or import and share audio from other apps
- Transcribe with Whisper Small or Parakeet v3
- Tap a line to hear it, and correct the text
- Search every transcript, and organize recordings with folders and tags
- Export as plain text, Markdown or subtitles
- Summaries and title suggestions with Apple Intelligence (iOS 26 or later)

It is not on the App Store yet: build it with Xcode 26 or newer, following the
[iOS instructions](mobile/ios/README.md#build-and-run).

---

## 🤖 Android app (development build)

<p align="center"><img src="images/amicoscript-android.gif" width="300" alt="AmicoScript for Android: record a note, transcribe it on-device, tap a line, browse bookmarks and notes, and search every transcript" /></p>

The same local-first experience on Android 10 and later (ARM64), with a Material 3
interface in the same stone-and-cobalt design. Models run fully on the phone:
Whisper runs after a one-time download, and it works in airplane mode.

- Record or import audio, then transcribe on-device with Whisper
- Tap a line to hear it, and correct the text
- Bookmarks and notes per recording, with on-device summaries where supported
- Optional speaker labels, separated locally with sherpa-onnx
- Search every transcript, and export as text, Markdown or subtitles

It is not on Google Play yet: sideload the APK from
[GitHub releases](https://github.com/seamoce/AmicoScript/releases/latest), following the
[Android instructions](mobile/android/README.md).

---

## ⛔️ Disclaimer
AmicoScript is a personal project and not affiliated with OpenAI or NVIDIA. It uses OpenAI's Whisper models and NVIDIA's Parakeet models, which are open-source, but AmicoScript itself is independently developed. Use at your own risk. I cannot guarantee the security, privacy, or performance of the application. Always review the code and understand how it works before running it on your machine.

## ⚡ Example

Upload a meeting recording → get a structured, time-stamped transcript you can search, edit, and export.

Paste a supported video URL in the drop area → AmicoScript fetches the audio and starts transcription automatically.

---

## 🖥️ Quick Start

### UV — one command, any OS (recommended)

```bash
uv tool install amicoscript
amicoscript
```

`uv` fetches a suitable Python itself, so nothing needs to be installed first.
([Don't have uv?](https://docs.astral.sh/uv/getting-started/installation/) —
`pipx install amicoscript` works the same way.) To run it once without
installing: `uvx amicoscript`.

This is the recommended route: nothing here is a downloaded application, so
neither Gatekeeper nor SmartScreen is involved. The zips below are unsigned and
both will object to them.

Speaker diarization is an optional extra:
```bash
uv tool install "amicoscript[diarization]"
```

On an **Apple Silicon Mac**, add Parakeet for much faster transcription on the
Mac's GPU (combine extras as `"amicoscript[diarization,parakeet]"`):
```bash
uv tool install "amicoscript[parakeet]"
```
Parakeet then appears in the model list. It detects the language itself (25
European languages) and ignores the language setting; translation still uses
Whisper. The downloadable Mac app already includes it on Apple Silicon; the
Docker images do not, because MLX only runs on macOS.

On **Linux**, that pulls PyPI's default torch (CUDA build, several GB). For a
CPU-only machine, name the CPU index:
```bash
uv tool install "amicoscript[diarization]" \
  --index https://download.pytorch.org/whl/cpu
```

Upgrade with `uv tool upgrade amicoscript`.

### Docker (servers & self-hosting)

Choose a tag from the [published Docker images](https://github.com/seamoce/AmicoScript/pkgs/container/amicoscript).
Use the Compose files from the same GitHub release. Use Docker Engine 28 or newer and Compose v2.

| Image tag | Use when | Platforms |
|---|---|---|
| `vX.Y.Z` | You want CPU transcription with speaker labels | Linux AMD64, ARM64 |
| `vX.Y.Z-slim` | You do not need speaker labels | Linux AMD64, ARM64 |
| `vX.Y.Z-cuda` | You have an NVIDIA GPU and the [Container Toolkit](https://docs.nvidia.com/datacenter/cloud-native/container-toolkit/latest/install-guide.html) | Linux AMD64 |

For a CPU image, replace `vX.Y.Z` with the tag you chose and run:

```bash
export AMICOSCRIPT_IMAGE_TAG=vX.Y.Z
docker compose -f docker-compose.yml -f docker-compose.override.yml \
  -f docker-compose.release.yml up -d
```

For the CUDA image, add `-f docker-compose.gpu.yml` before `-f docker-compose.release.yml`.
Open http://127.0.0.1:8002. This setup listens on the host's loopback interface only.
To upgrade, change `AMICOSCRIPT_IMAGE_TAG` and run the same command.
Keep the same Compose project to reuse your recordings, settings, and models.

To build from source instead, run `docker compose up --build` for the default CPU image.
For slim or CUDA, include `docker-compose.override.yml` and the matching build override:

```bash
docker compose -f docker-compose.yml -f docker-compose.override.yml \
  -f docker-compose.slim.yml up -d --build
```

Replace `docker-compose.slim.yml` with `docker-compose.gpu.yml` to build CUDA from source.

#### Production deployment with HTTPS (Traefik)

If you're running behind a [Traefik](https://traefik.io/) reverse proxy, use the production override:

```bash
cp .env.example .env
# Edit .env and fill in APP_DOMAIN, TRAEFIK_NETWORK, TRAEFIK_CERTRESOLVER
docker compose -f docker-compose.yml -f docker-compose.prod.yml up -d
```

`docker-compose.prod.yml` adds Traefik labels and joins the Traefik Docker network.
Traefik handles TLS and Let's Encrypt certificates. To pull a versioned image,
set `AMICOSCRIPT_IMAGE_TAG` and add `-f docker-compose.release.yml` last.
Do not include the local override in production.

> 🔐 **Set a password before exposing AmicoScript.** Requests from anywhere other
> than the machine it runs on are refused until one exists — the app fails closed
> rather than publishing your transcripts. Set `AMICOSCRIPT_PASSWORD` in `.env`,
> or open the app on the host and use **Settings → Security and backup → Set password**. Local use is
> unaffected: on a laptop AmicoScript never asks for anything.
>
> If something else already guards the app (an SSO proxy, Traefik basic-auth),
> set `AMICOSCRIPT_AUTH=off`. See [docs/doc.md](docs/doc.md#authentication).

---

### Local

```bash
pip install -r backend/requirements.txt
pip install -r backend/requirements-diarization.txt   # optional: speaker labels
pip install parakeet-mlx                              # optional: Parakeet, Apple Silicon only

npm ci --prefix web && npm run build --prefix web     # builds the Web UI (needs Node.js 22+)

python run.py
```

The diarization line is PyTorch and pyannote. Skip it and everything except
speaker diarization works; from a source checkout nothing is downloaded on
your behalf to make up the difference. Re-run the asset build after pulling Web UI changes.

`run.py` opens a native desktop window when `pywebview` is installed, and falls
back to a system browser tab when it is not. Override with `AMICOSCRIPT_UI`:

| Value | Behaviour |
|-------|-----------|
| `window` (default) | Native window — WKWebView on macOS, WebView2 on Windows |
| `browser` | Serve only, open the default browser |
| `none` | Serve only, open nothing (same as `AMICOSCRIPT_NO_BROWSER=1`) |

On Linux the native window needs system WebKitGTK (`gir1.2-webkit2-4.1` +
`python3-gi`); without it the app degrades to a browser tab. See
[docs/desktop-shell.md](docs/desktop-shell.md).

### Terminal (TUI)

Prefer the keyboard? AmicoScript also ships a terminal interface — same
backend, no browser needed.

```bash
./tui.sh      # macOS/Linux — installs TUI deps on first run, then launches
tui.bat       # Windows
```

See [tui/README.md](tui/README.md) for keybindings and screenshots. The web
UI's Help modal also has a one-click "Copy command" for this.

### Tests

```bash
pytest -q
```

## 📦 Download installer (unsigned binaries)

> 💡 **Prefer `uv tool install`?** See [Quick Start → UV](#-quick-start) above — it
> is the recommended route and avoids Gatekeeper / SmartScreen warnings entirely.

To download the app, open [GitHub Releases](https://github.com/seamoce/AmicoScript/releases/latest)
and choose the ZIP for Windows, macOS, or Linux. The apps are not code
signed, so Windows SmartScreen and macOS Gatekeeper warn you the first time you
open them; for macOS, see the steps below.

There is one download per platform — no separate CPU and GPU builds. The app
checks for an NVIDIA GPU on the machine it is running on and fetches the
matching PyTorch runtime the first time a job needs one, which is the first
time you ask for speaker diarization, or the first job on a GPU. Transcribing
on a CPU-only machine downloads nothing. See
[docs/runtime-pack.md](docs/runtime-pack.md) if you want to pin the choice or
work offline.

### macOS: Running unsigned apps (Not disabling Gatekeeper)

This applies to the downloaded `.app` only. `uv tool install amicoscript`
(above) skips all of it — Gatekeeper gates downloaded applications, and a wheel
installed into your own environment is not one.

1. Download the latest release from the Releases page.
2. Because the app is not signed by Apple, macOS will initially block it. Open System Settings → Privacy & Security and enable "App Store and identified developers" (allow apps downloaded from App Store and identified developers).
3. Unzip the downloaded file. Double-click the application file (`AmicoScript.app`). macOS will prevent it from opening because it's from an unidentified developer.
4. In System Settings → Privacy & Security, click the "Open Anyway" button next to the blocked app, then confirm when prompted to allow the application to run.
5. The app will launch normally after confirmation.

`run.py` will download `ffmpeg` automatically on first run.

---

## 🔒 Privacy policy

This program will not transfer any information to other networked systems unless specifically requested by the user or the person installing or operating it. Audio, transcripts and library data stay on your machine.

The app does make these network requests, none of which include your recordings or transcripts:

- **Update check** — on startup, reads the latest release version from the GitHub API (`api.github.com`).
- **First-use downloads** — fetches the ffmpeg binary (via `ffbinaries.com`) if none is installed, Whisper or Parakeet models from Hugging Face the first time you pick a model, and the PyTorch runtime (from PyPI / the PyTorch package index) the first time a job needs diarization or a GPU. See [docs/runtime-pack.md](docs/runtime-pack.md) to work offline.

Features you turn on yourself send data to the endpoint you choose, under that service's own privacy policy:

- **Speaker diarization** downloads pyannote models from Hugging Face using your own token.
- **URL import** downloads media from the site you paste (YouTube, Vimeo, …) via yt-dlp.
- **AI analysis** sends transcript text to the LLM server you configure (local Ollama by default; a remote provider such as OpenRouter only if you set one).
- **Cloud Power** sends audio to your own Google Colab session through the ngrok URL you paste.
- **Benchmark** downloads a short public sample clip from GitHub.

## 🧪 Performance

Performance depends on your hardware (CPU/GPU) and selected model size.

- Larger models → better accuracy
- Smaller models → faster processing
- On an Apple Silicon Mac, Parakeet runs on the GPU: a 10-minute recording took
  20 s, against 81 s with Whisper small and 506 s with Whisper large-v3

**Run the built-in benchmark** from **Settings → New transcriptions** to measure inference speed on your machine (RTF across tiny/small/medium models). Results can be shared to the community — see [BENCHMARKS.md](BENCHMARKS.md) for real-world numbers from different hardware.

If performance on your machine is not acceptable and you are fine with releasing a bit of local-first philosophy, take a look at the Google Colab section.

---

## ☁️ Optional: Cloud Power (Google Colab)

If you don't have a powerful local GPU, you can offload the heavy transcription workload to Google Colab for free while keeping the application and your file library strictly local. This option is absolutely optional.

1. In **Settings → New transcriptions**, turn on **Use Cloud Power**.
2. Click **Open the notebook in Colab** — this opens the notebook directly in Google Colab without any manual upload.
3. In Colab, go to **Runtime > Change runtime type** and select **T4 GPU**.

![Colab Runtime Setup](images/colab_runtime_type.png)

![Colab GPU Setup](images/colab_runtime_gpu.png)

4. Run **Cell 1** to install dependencies (~2–4 min).
5. Get your free [ngrok authtoken](https://dashboard.ngrok.com/get-started/your-authtoken), paste it into `NGROK_AUTH_TOKEN` in **Cell 2**, then run it.

![Ngrok Token](images/ngrok_token.png)

![Ngrok Colab](images/ngrok_colab_token.png)

6. Copy the generated `.ngrok-free.app` URL and paste it into the **ngrok URL** field in AmicoScript.

> The ngrok URL changes every session — re-paste it each time you restart the notebook.

Your files will now be seamlessly processed on the cloud GPU, but saved and managed exclusively on your local machine!

---

## 📞 Optional: Automatic Meeting Recording (beta)

AmicoScript can notice when you are in a call, record it, and hand the audio to
the normal transcription queue when the call ends — so a meeting turns into a
searchable transcript without you touching anything.

Detection is entirely local: it inspects which processes are holding your
speakers and microphone. No meeting APIs, no calendar access, nothing leaves
your machine. It recognises dedicated meeting apps (Teams, Zoom, Webex,
GoToMeeting, Whereby, RingCentral) whenever they play audio, and catches browser
meetings such as Google Meet plus chat-app calls (WhatsApp, Telegram, Signal,
Slack, Discord) by spotting any app using your microphone and speakers at the
same time.

**Turning it on:** open **Settings → Calls** → *Record calls automatically*. Nothing is ever recorded until you flip that switch.

- **Packaged app:** the helper is built in. Just use the toggle.
- **Docker / running from source:** the app cannot reach your host's audio, so a
  small background helper is installed separately. A banner offers the right
  one-click installer for your system (`setup.bat`, `setup.command` or
  `setup.sh`). No admin rights needed.
  See [scripts/meeting_watcher/README.md](scripts/meeting_watcher/README.md).

| | Supported | Needs |
|---|---|---|
| Windows | ✅ | nothing extra |
| macOS | ✅ | **macOS 14.2+**, and one permission you must grant by hand — see below |
| Linux | ✅ | `pactl`/`parec` (`pulseaudio-utils`); PulseAudio or PipeWire |

While a meeting is being captured you get a red **Recording** chip with a live
timer in the app, desktop notifications when recording starts and stops, and on
Windows a coloured tray icon (right-click to pause). Recordings shorter than 15
seconds are discarded as false triggers. Meetings are transcribed with the same
model, language and diarization settings chosen on the Transcribe page.

> **macOS permission.** Recording the computer's audio needs *Screen & System
> Audio Recording* consent. When it is missing macOS does not refuse — it hands
> back a **silent** recording while reporting success. AmicoScript detects that
> and tells you rather than filing an empty meeting, but you have
> to grant it yourself in System Settings. The packaged app prompts for it; a
> watcher started from a terminal or a login agent does not. Details in the
> [watcher README](scripts/meeting_watcher/README.md#the-permission-and-why-it-is-unusual).

> ⚠️ **Recording a conversation may require the consent of everyone involved and
> may be restricted by your employer's policy or local law. Make sure you are
> allowed to record before enabling this.**

---

## 🧩 Optional: Speaker Diarization

Uses `pyannote` and requires a Hugging Face token.

See full setup instructions in:
[Documentation](docs/doc.md)

## 🤖 AI Analysis & LLM

AmicoScript can call a local LLM to produce analyses from transcripts — summaries, action-item extraction, full translations, or custom-prompt runs. Key notes:

**Setting it up:** open **Settings → AI** and either pick your tool
from the list — Ollama, LM Studio, Unsloth Studio, llama.cpp, vLLM, Jan, LocalAI,
OpenRouter, or anything OpenAI-compatible — or press **Auto-detect a running server**
and let AmicoScript scan for one. It fills in the address, tells you whether a key is
needed and what it looks like, and offers the models that server already has.

- With Ollama, **Browse** lists current models (Qwen 3.5, Gemma 4, Llama 3.2…)
  with their download size, and downloads them with a progress bar.
- Paste the address in whatever form your tool showed it. `http://localhost:1234`,
  `.../v1` and a full `.../v1/chat/completions` all work; AmicoScript normalises it
  and tells you what it changed.
- **Docker just works.** The compose file maps `host.docker.internal`, and
  addresses typed as `localhost` are rewritten to it automatically, with a note
  explaining why. Your LLM still has to listen beyond loopback
  (`OLLAMA_HOST=0.0.0.0` for Ollama, "Serve on Local Network" for LM Studio).
- **Hosted providers are opt-in.** Audio never leaves your machine, but a hosted
  provider receives the transcript text. OpenRouter and any remote address are
  gated behind a confirmation, and analyses refuse to run until you give it.
- Test the connection from the UI or via `POST /api/llm/test-connection` — failures
  say which tool is not running, whether the key is wrong, or whether the address
  has a stray `/v1`.
- Per-recording analyses: `POST /api/recordings/{recording_id}/analyses`,
  `GET /api/recordings/{recording_id}/analyses`.

See [docs/doc.md](docs/doc.md#which-backends-work) for the full provider table.

---

## 📚 Documentation

Full documentation (API, setup, details):

[Documentation](docs/doc.md) · [Desktop shell (window, packaging, Tauri roadmap)](docs/desktop-shell.md)

**[API reference](https://seamoce.github.io/AmicoScript/api.html)** — every endpoint the UI uses,
generated from the FastAPI routes with `python scripts/generate_openapi.py` and published with the
site. A running install serves the same thing at `http://localhost:8002/docs`.

---

## 🏗️ Architecture (brief)

The Web UI, desktop window, and TUI share a local backend. You can export the SQLite metadata and managed recordings as a library backup.

---

## 🗺️ Roadmap

See [docs/ROADMAP.md](docs/ROADMAP.md) for full priority breakdown.

**Currently planned:**
- Speaker library — recognise recurring voices across recordings
- Tauri desktop shell

---

## 🤝 Contributing

Feedback, issues, and contributions are welcome. See [CONTRIBUTING.md](CONTRIBUTING.md) for how to get started.

---

## ⭐ Star & Share

If AmicoScript saves you time, a star helps others discover it.

💬 Join the community on **[Telegram @amicoscript](https://t.me/amicoscript)** — share feedback, request features, show what you built.

---

## ⚖️ License

This project is licensed under the **MIT License**. See the [LICENSE](LICENSE) file for more details.
