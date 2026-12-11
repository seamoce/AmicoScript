#!/usr/bin/env python3
"""Record the README demo GIF (images/amicoscript-demo.gif) from the real web UI.

    venv/bin/python scripts/record_demo_gif.py [--output images/amicoscript-demo.gif]

Needs macOS (the clips are spoken with `say`), Google Chrome, ffmpeg, and the
project venv (it starts run.py and uses `requests` and `websockets`). Build the
web UI first (`cd web && npm run build`): the demo shows what frontend/ serves.

Everything runs in a throwaway folder: a fresh HOME for the app, so your own
library is never read or shown. Whisper models come from your usual cache.
The demo transcribes a clip live, plays a line, searches, opens Export, and
browses the library and a folder. The wait while it transcribes is sped up 4x.
"""
from __future__ import annotations

import argparse
import asyncio
import base64
import json
import os
import shutil
import subprocess
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

import requests
import websockets

ROOT = Path(__file__).resolve().parents[1]
CHROME = "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome"
W, H = 1280, 760
GIF_WIDTH, GIF_FPS = 1100, 12
WAIT_SPEEDUP = 4

LIVE_CLIP = "Weekly product sync.m4a"
CLIPS: dict[str, list[tuple[str, str]]] = {
    LIVE_CLIP: [
        ("Samantha", "Good morning everyone. Let's start with the release. Version two is feature complete, and the new interface is ready for testing."),
        ("Daniel", "Great. I ran the Docker images last night. The slim image is about half the size, and everything passed the smoke tests."),
        ("Samantha", "Perfect. Then the plan is simple. Marco finishes the release notes by Friday, and we publish on Monday morning."),
        ("Daniel", "One thing to remember: we need to make the container registry public before we announce it."),
    ],
    "Customer interview - Laura.m4a": [
        ("Karen", "I mostly record interviews for my research, and I can't upload them to a cloud service because of privacy rules."),
        ("Fred", "So running everything on your laptop is the main reason you chose it?"),
        ("Karen", "Exactly. And the subtitles export saves me hours every week."),
    ],
    "Lecture notes - week 3.m4a": [
        ("Moira", "Today we look at how speech recognition models turn audio into text, and why smaller models trade accuracy for speed."),
    ],
    "Podcast draft.m4a": [
        ("Rishi", "Welcome back to the show. This week we talk about local first software and why your data should stay on your own machine."),
    ],
}
# The library the demo opens onto: folder and tags for each pre-transcribed clip.
SEED = {
    "Customer interview - Laura.m4a": ("Research", ["interview", "privacy"]),
    "Lecture notes - week 3.m4a": ("Research", ["lecture"]),
    "Podcast draft.m4a": ("Team", ["podcast", "privacy"]),
}


def make_audio(work: Path) -> Path:
    audio, parts = work / "audio", work / "parts"
    audio.mkdir()
    parts.mkdir()
    for n, (name, lines) in enumerate(CLIPS.items()):
        files = []
        for i, (voice, text) in enumerate(lines):
            f = parts / f"{n}-{i}.aiff"
            subprocess.run(["say", "-v", voice, "-r", "185", "-o", str(f), text], check=True)
            files.append(f)
        listing = parts / "list.txt"
        listing.write_text("".join(f"file '{p}'\n" for p in files))
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "concat", "-safe", "0", "-i", str(listing),
                        "-c:a", "aac", "-b:a", "96k", str(audio / name)], check=True)
    return audio


def start_server(work: Path, port: int) -> subprocess.Popen:
    home = Path.home()
    env = {
        **os.environ,
        # Keep model caches where they already are; everything else goes to the fresh HOME.
        "HF_HOME": os.environ.get("HF_HOME", str(home / ".cache" / "huggingface")),
        "XDG_CACHE_HOME": os.environ.get("XDG_CACHE_HOME", str(home / ".cache")),
        "AMICO_CACHE_DIR": os.environ.get("AMICO_CACHE_DIR", str(home / ".cache" / "amicoscript")),
        "HOME": str(work / "home"),
        "AMICOSCRIPT_PORT": str(port),
        "AMICOSCRIPT_NO_BROWSER": "1",
        "AMICOSCRIPT_AUTH": "off",
    }
    (work / "home").mkdir()
    log = open(work / "server.log", "w")
    proc = subprocess.Popen([sys.executable, str(ROOT / "run.py")], cwd=ROOT, env=env, stdout=log, stderr=log)
    for _ in range(120):
        try:
            requests.get(f"http://127.0.0.1:{port}/", timeout=1)
            return proc
        except requests.RequestException:
            time.sleep(0.5)
    proc.terminate()
    raise SystemExit(f"The app did not start; see {work / 'server.log'}")


def seed_library(base: str, audio: Path) -> None:
    for name in SEED:
        with open(audio / name, "rb") as fh:
            r = requests.post(f"{base}/api/transcribe", files={"file": (name, fh)}, data={"model": "small", "language": "en"})
        r.raise_for_status()
    deadline = time.time() + 600
    while time.time() < deadline:
        recs = requests.get(f"{base}/api/library").json()
        recs = recs if isinstance(recs, list) else next(v for v in recs.values() if isinstance(v, list))
        if len(recs) == len(SEED) and all(r["status"] == "done" for r in recs):
            break
        time.sleep(1)
    else:
        raise SystemExit("Seeding the demo library timed out.")

    folders = {n: requests.post(f"{base}/api/folders", data={"name": n}).json()["id"] for n in dict.fromkeys(f for f, _ in SEED.values())}
    tag_names = list(dict.fromkeys(t for _, ts in SEED.values() for t in ts))
    tags = {n: requests.post(f"{base}/api/tags", data={"name": n}).json()["id"] for n in tag_names}
    for rec in recs:
        folder, rec_tags = SEED[rec["filename"]]
        requests.patch(f"{base}/api/recordings/{rec['id']}", data={"folder_id": folders[folder]}).raise_for_status()
        for t in rec_tags:
            requests.post(f"{base}/api/recordings/{rec['id']}/tags/{tags[t]}").raise_for_status()


CURSOR_JS = r"""
(() => {
  if (document.getElementById('__demo_cursor')) return;
  const c = document.createElement('div');
  c.id = '__demo_cursor';
  c.innerHTML = '<svg width="22" height="22" viewBox="0 0 24 24"><path d="M4 2l16 10-7 1.5L10 21z" fill="#1c2629" stroke="white" stroke-width="1.6" stroke-linejoin="round"/></svg>';
  Object.assign(c.style, {position:'fixed', left:'0px', top:'0px', zIndex: 2147483647, pointerEvents:'none',
    transform:'translate(640px, 420px)', transition:'transform 700ms cubic-bezier(.4,0,.2,1)'});
  document.documentElement.appendChild(c);
  window.__moveCursor = (x, y, ms) => { c.style.transitionDuration = ms + 'ms'; c.style.transform = `translate(${x}px, ${y}px)`; };
  window.__ripple = (x, y) => {
    const r = document.createElement('div');
    Object.assign(r.style, {position:'fixed', left:(x-14)+'px', top:(y-14)+'px', width:'28px', height:'28px', borderRadius:'50%',
      background:'rgba(46,73,201,.35)', zIndex:2147483646, pointerEvents:'none', transition:'transform 450ms ease-out, opacity 450ms ease-out'});
    document.documentElement.appendChild(r);
    requestAnimationFrame(() => { r.style.transform = 'scale(2.2)'; r.style.opacity = '0'; });
    setTimeout(() => r.remove(), 500);
  };
})();
"""


class CDP:
    def __init__(self, ws):
        self.ws, self.n, self.pending, self.frames = ws, 0, {}, []
        self.cursor = [640.0, 420.0]

    async def reader(self):
        async for raw in self.ws:
            msg = json.loads(raw)
            if "id" in msg and msg["id"] in self.pending:
                self.pending.pop(msg["id"]).set_result(msg)
            elif msg.get("method") == "Page.screencastFrame":
                p = msg["params"]
                self.frames.append((time.monotonic(), p["data"]))
                asyncio.create_task(self.send("Page.screencastFrameAck", sessionId=p["sessionId"]))

    async def send(self, method, **params):
        self.n += 1
        fut = asyncio.get_running_loop().create_future()
        self.pending[self.n] = fut
        await self.ws.send(json.dumps({"id": self.n, "method": method, "params": params}))
        msg = await fut
        if "error" in msg:
            raise RuntimeError(f"{method}: {msg['error']}")
        return msg.get("result", {})

    async def js(self, expr):
        r = await self.send("Runtime.evaluate", expression=expr, awaitPromise=True, returnByValue=True)
        if "exceptionDetails" in r:
            raise RuntimeError(r["exceptionDetails"])
        return r.get("result", {}).get("value")

    async def center(self, el_js):
        r = await self.js(f"(() => {{ const e = {el_js}; if (!e) return null; e.scrollIntoView({{block:'nearest'}}); const b = e.getBoundingClientRect(); return [b.x + b.width/2, b.y + b.height/2]; }})()")
        if not r:
            raise RuntimeError(f"Not on the page: {el_js}")
        return r

    async def move(self, x, y, ms=700):
        await self.js(f"window.__moveCursor({x - 3}, {y - 2}, {ms})")
        steps = max(4, ms // 40)
        x0, y0 = self.cursor
        for i in range(1, steps + 1):
            t = i / steps
            t = t * t * (3 - 2 * t)
            await self.send("Input.dispatchMouseEvent", type="mouseMoved", x=x0 + (x - x0) * t, y=y0 + (y - y0) * t)
            await asyncio.sleep(ms / 1000 / steps)
        self.cursor = [x, y]

    async def click(self, el_js, pause=0.35):
        x, y = await self.center(el_js)
        await self.move(x, y)
        await asyncio.sleep(pause)
        await self.js(f"window.__ripple({x}, {y})")
        for t in ("mousePressed", "mouseReleased"):
            await self.send("Input.dispatchMouseEvent", type=t, x=x, y=y, button="left", clickCount=1)

    async def type(self, text, delay=0.07):
        for ch in text:
            await self.send("Input.insertText", text=ch)
            await asyncio.sleep(delay)

    async def wait_for(self, cond_js, timeout=120):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            if await self.js(cond_js):
                return
            await asyncio.sleep(0.2)
        raise RuntimeError(f"Timed out waiting for: {cond_js}")


def button(text):
    return f"[...document.querySelectorAll('button')].find(b => b.innerText.trim() === {json.dumps(text)})"


async def record(app_url: str, clip: Path, work: Path, debug_port: int) -> tuple[list, float, float]:
    """Returns frames and the start and end of the transcription wait."""
    chrome = subprocess.Popen(
        [CHROME, "--headless=new", f"--remote-debugging-port={debug_port}", f"--user-data-dir={work / 'chrome'}",
         f"--window-size={W},{H}", "--hide-scrollbars", "--autoplay-policy=no-user-gesture-required", "--mute-audio",
         "--no-first-run", "--lang=en-US", "--force-device-scale-factor=1", "about:blank"],
        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    try:
        page = None
        for _ in range(100):
            try:
                tabs = json.load(urllib.request.urlopen(f"http://127.0.0.1:{debug_port}/json"))
                page = next(t for t in tabs if t["type"] == "page")
                break
            except Exception:
                await asyncio.sleep(0.2)
        if not page:
            raise SystemExit("Chrome did not start.")
        async with websockets.connect(page["webSocketDebuggerUrl"], max_size=None) as ws:
            cdp = CDP(ws)
            reader = asyncio.create_task(cdp.reader())
            for domain in ("Page", "DOM", "Runtime"):
                await cdp.send(f"{domain}.enable")
            await cdp.send("Emulation.setLocaleOverride", locale="en-US")
            await cdp.send("Emulation.setDeviceMetricsOverride", width=W, height=H, deviceScaleFactor=1, mobile=False)
            await cdp.send("Page.addScriptToEvaluateOnNewDocument", source=
                           "try{localStorage.setItem('watcherSetupDismissed','1');localStorage.setItem('drawerOpen','1')}catch(e){}")
            await cdp.send("Page.navigate", url=app_url)
            await cdp.wait_for("!!document.getElementById('drop-zone') && document.querySelectorAll('[role=treeitem]').length > 0")
            await asyncio.sleep(1.0)
            await cdp.js(CURSOR_JS)
            await cdp.send("Page.startScreencast", format="jpeg", quality=92, maxWidth=W, maxHeight=H, everyNthFrame=1)
            await asyncio.sleep(1.6)

            # Add a file. Clicking the button would open a native picker, so set the input directly.
            x, y = await cdp.center(button("Choose files"))
            await cdp.move(x, y)
            await asyncio.sleep(0.3)
            await cdp.js(f"window.__ripple({x},{y})")
            doc = await cdp.send("DOM.getDocument")
            node = await cdp.send("DOM.querySelector", nodeId=doc["root"]["nodeId"], selector="#file-input")
            await cdp.send("DOM.setFileInputFiles", files=[str(clip)], nodeId=node["nodeId"])
            await asyncio.sleep(1.4)

            # Point at the options sentence, then transcribe.
            x, y = await cdp.center("document.querySelector('main select')")
            await cdp.move(x, y, 900)
            await asyncio.sleep(0.8)
            await cdp.click("[...document.querySelectorAll('main button')].find(b => b.innerText.trim() === 'Transcribe')")
            wait_start = time.monotonic() + 0.5
            await cdp.wait_for("!!document.querySelector('main h1') && /Weekly/.test(document.querySelector('main h1').innerText) && document.querySelectorAll('[aria-label^=\"Play from\"]').length >= 3", 300)
            wait_end = time.monotonic()
            await asyncio.sleep(1.5)

            # Play from a line.
            await cdp.click("document.querySelectorAll('[aria-label^=\"Play from\"]')[1]")
            await asyncio.sleep(3.0)
            await cdp.js("document.querySelector('audio')?.pause()")
            await asyncio.sleep(0.6)

            # Search the transcript.
            await cdp.click("document.querySelector('input[placeholder=\"Search this transcript\"]')")
            await cdp.type("registry")
            await asyncio.sleep(1.8)

            # Export menu.
            await cdp.click(button("Export"))
            await asyncio.sleep(1.8)
            await cdp.js("document.querySelector('div.fixed.inset-0.z-40')?.click()")
            await asyncio.sleep(0.4)

            # Library, a folder, and back.
            library = "[...document.querySelectorAll('nav button')].find(b => b.innerText.trim() === 'Library')"
            await cdp.click(library)
            await asyncio.sleep(2.2)
            x, y = await cdp.center("[...document.querySelectorAll('main button')].find(b => /Customer interview/.test(b.innerText))")
            await cdp.move(x, y, 800)
            await asyncio.sleep(1.0)
            await cdp.click("[...document.querySelectorAll('[role=treeitem]')].find(e => /Research/.test(e.innerText))")
            await asyncio.sleep(2.0)
            await cdp.click(library)
            await asyncio.sleep(1.5)

            await cdp.send("Page.stopScreencast")
            reader.cancel()
            return cdp.frames, wait_start, wait_end
    finally:
        chrome.terminate()


def encode(frames: list, wait_start: float, wait_end: float, work: Path, output: Path) -> None:
    fdir = work / "frames"
    fdir.mkdir()
    t0 = frames[0][0]
    with open(fdir / "frames.txt", "w") as listing:
        for i, (ts, data) in enumerate(frames):
            (fdir / f"f{i:05d}.jpg").write_bytes(base64.b64decode(data))
            dur = (frames[i + 1][0] - ts) if i + 1 < len(frames) else 1.0
            listing.write(f"file 'f{i:05d}.jpg'\nduration {dur:.3f}\n")
        listing.write(f"file 'f{len(frames) - 1:05d}.jpg'\n")
    raw = work / "raw.mp4"
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "concat", "-safe", "0", "-i", str(fdir / "frames.txt"),
                    "-vf", "fps=25,format=yuv420p", "-c:v", "libx264", "-crf", "18", str(raw)], check=True)
    a, b = wait_start - t0, wait_end - t0
    cut = (f"[0:v]trim=0:{a:.2f},setpts=PTS-STARTPTS[a];"
           f"[0:v]trim={a:.2f}:{b:.2f},setpts=(PTS-STARTPTS)/{WAIT_SPEEDUP}[b];"
           f"[0:v]trim={b:.2f},setpts=PTS-STARTPTS[c];[a][b][c]concat=n=3:v=1,"
           f"fps={GIF_FPS},scale={GIF_WIDTH}:-1:flags=lanczos")
    palette = work / "palette.png"
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", str(raw), "-filter_complex",
                    cut + ",palettegen=max_colors=128:stats_mode=diff", str(palette)], check=True)
    subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", str(raw), "-i", str(palette), "-filter_complex",
                    cut + "[x];[x][1:v]paletteuse=dither=bayer:bayer_scale=4:diff_mode=rectangle", str(output)], check=True)


def main() -> None:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument("--output", type=Path, default=ROOT / "images" / "amicoscript-demo.gif")
    ap.add_argument("--port", type=int, default=8013, help="port for the throwaway app instance")
    ap.add_argument("--keep", action="store_true", help="keep the work folder (frames, logs) for inspection")
    args = ap.parse_args()
    for tool in ("say", "ffmpeg"):
        if not shutil.which(tool):
            raise SystemExit(f"{tool} is required.")
    if not Path(CHROME).exists():
        raise SystemExit("Google Chrome is required.")

    work = Path(tempfile.mkdtemp(prefix="amicoscript-demo-"))
    server = None
    try:
        print("Speaking the demo clips…")
        audio = make_audio(work)
        print("Starting a throwaway AmicoScript…")
        server = start_server(work, args.port)
        base = f"http://127.0.0.1:{args.port}"
        print("Transcribing the library it opens onto…")
        seed_library(base, audio)
        print("Recording…")
        frames, ws, we = asyncio.run(record(base + "/", audio / LIVE_CLIP, work, args.port + 1000))
        print(f"Encoding {len(frames)} frames…")
        encode(frames, ws, we, work, args.output)
        print(f"Wrote {args.output} ({args.output.stat().st_size / 1e6:.1f} MB)")
    finally:
        if server and server.poll() is None:
            server.terminate()
            server.wait(timeout=20)
        if args.keep:
            print(f"Work folder kept: {work}")
        else:
            shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    main()
