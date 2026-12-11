<script lang="ts">
  import { onDestroy } from "svelte";
  import { acquireMicrophone } from "$lib/microphone";
  import { handleFile } from "$lib/jobs.svelte";
  import ModalScrim from "../shell/ModalScrim.svelte";

  let { open, onClose }: { open: boolean; onClose: () => void } = $props();

  type Phase = "idle" | "recording" | "paused" | "review";
  let phase = $state<Phase>("idle");
  let error = $state("");
  let elapsedMs = $state(0);
  let reviewUrl = $state("");

  let permission = $state<AbortController | null>(null);
  let recorder: MediaRecorder | null = null;
  let chunks: Blob[] = [];
  let recorded: Blob | null = null;
  let timer: ReturnType<typeof setInterval> | undefined;
  // Time banked before the current recording stretch, and when that stretch began.
  let bankedMs = 0;
  let stretchStart = 0;

  function fmt(ms: number): string {
    const total = Math.floor(ms / 1000);
    const m = Math.floor(total / 60);
    return `${m}:${String(total % 60).padStart(2, "0")}`;
  }

  function tick(): void {
    elapsedMs = bankedMs + (phase === "recording" ? Date.now() - stretchStart : 0);
  }

  function stopTimer(): void {
    if (timer) clearInterval(timer);
    timer = undefined;
  }

  function releaseMic(): void {
    recorder?.stream.getTracks().forEach((t) => t.stop());
  }

  function reset(): void {
    permission?.abort();
    permission = null;
    stopTimer();
    if (recorder) {
      recorder.ondataavailable = null;
      recorder.onstop = null;
      if (recorder.state !== "inactive") recorder.stop();
    }
    releaseMic();
    recorder = null;
    chunks = [];
    recorded = null;
    if (reviewUrl) URL.revokeObjectURL(reviewUrl);
    reviewUrl = "";
    bankedMs = 0;
    elapsedMs = 0;
    error = "";
    phase = "idle";
  }

  function close(): void {
    reset();
    onClose();
  }

  function pickMimeType(): string {
    for (const type of ["audio/webm;codecs=opus", "audio/webm", "audio/ogg;codecs=opus", "audio/mp4"]) {
      if (MediaRecorder.isTypeSupported(type)) return type;
    }
    return "";
  }

  async function start(): Promise<void> {
    error = "";
    if (!navigator.mediaDevices?.getUserMedia || typeof MediaRecorder === "undefined") {
      error = "This browser can't record audio. Try Chrome, Edge, Firefox or Safari.";
      return;
    }
    if (permission || !open || phase !== "idle") return;
    const request = new AbortController();
    permission = request;
    let stream: MediaStream | null = null;
    try {
      stream = await acquireMicrophone(request.signal);
      if (!stream) return;
      if (request.signal.aborted || !open) {
        stream.getTracks().forEach((track) => track.stop());
        return;
      }
      const mimeType = pickMimeType();
      recorder = new MediaRecorder(stream, mimeType ? { mimeType } : {});
    } catch {
      stream?.getTracks().forEach((track) => track.stop());
      if (!request.signal.aborted) error = "AmicoScript couldn't use the microphone. Check microphone access and try again.";
      return;
    } finally {
      if (permission === request) permission = null;
    }
    chunks = [];
    recorder.ondataavailable = (e) => {
      if (e.data.size > 0) chunks.push(e.data);
    };
    recorder.onstop = () => {
      releaseMic();
      recorded = new Blob(chunks, { type: recorder?.mimeType || "audio/webm" });
      reviewUrl = URL.createObjectURL(recorded);
      phase = "review";
    };
    try {
      recorder.start(1000);
    } catch {
      reset();
      error = "Could not start recording from the microphone.";
      return;
    }
    bankedMs = 0;
    stretchStart = Date.now();
    phase = "recording";
    tick();
    timer = setInterval(tick, 250);
  }

  function togglePause(): void {
    if (!recorder) return;
    if (phase === "recording") {
      recorder.pause();
      bankedMs += Date.now() - stretchStart;
      phase = "paused";
    } else if (phase === "paused") {
      recorder.resume();
      stretchStart = Date.now();
      phase = "recording";
    }
    tick();
  }

  function stop(): void {
    if (!recorder || recorder.state === "inactive") return;
    if (phase === "recording") bankedMs += Date.now() - stretchStart;
    phase = "paused";
    tick();
    stopTimer();
    recorder.stop();
  }

  function useRecording(): void {
    if (!recorded) return;
    // The server picks a decoder from the file's contents, but only accepts
    // known extensions: WebM/Opus goes in as .ogg, Safari's MP4 audio as .m4a.
    const ext = recorded.type.includes("mp4") ? "m4a" : "ogg";
    const stamp = new Date().toISOString().replace(/[:.]/g, "-").slice(0, 19);
    handleFile(new File([recorded], `recording-${stamp}.${ext}`, { type: recorded.type }));
    close();
  }

  onDestroy(reset);
</script>

<ModalScrim {open} onClose={close}>
  <div
    role="dialog"
    aria-modal="true"
    aria-labelledby="mic-title"
    class="w-full max-w-md rounded-2xl bg-surface p-6 shadow-xl"
  >
    <div class="mb-4 flex items-center justify-between">
      <h2 id="mic-title" class="text-lg font-semibold text-ink">Record from the microphone</h2>
      <button type="button" onclick={close} class="text-ink-muted hover:text-ink" aria-label="Close">
        <svg class="h-4 w-4" fill="none" stroke="currentColor" stroke-width="2" viewBox="0 0 24 24" aria-hidden="true"><path stroke-linecap="round" stroke-linejoin="round" d="M6 18L18 6M6 6l12 12" /></svg>
      </button>
    </div>

    {#if phase === "idle"}
      <p class="mb-5 text-[15px] text-ink-muted">The recording stays on this computer. When you stop, you can listen back before adding it.</p>
      <div class="flex justify-end gap-2">
        <button type="button" onclick={close} class="h-11 rounded-xl px-4 text-[15px] text-ink-muted hover:bg-surface-alt">Cancel</button>
        <button type="button" onclick={start} disabled={permission !== null} class="h-11 rounded-xl bg-brand px-4 text-[15px] text-white hover:bg-brand-hover">Start recording</button>
      </div>
    {:else if phase === "recording" || phase === "paused"}
      <div class="mb-5 flex items-center gap-3" aria-live="polite">
        <span class="relative flex h-4 w-4">
          {#if phase === "recording"}<span class="absolute inline-flex h-full w-full animate-ping rounded-full bg-danger opacity-60"></span>{/if}
          <span class="relative inline-flex h-4 w-4 rounded-full {phase === 'recording' ? 'bg-danger' : 'bg-ink-muted'}"></span>
        </span>
        <span class="text-[15px] text-ink-muted">{phase === "recording" ? "Recording…" : "Paused"}</span>
        <span class="ml-auto font-mono text-2xl tabular-nums text-ink">{fmt(elapsedMs)}</span>
      </div>
      <div class="flex justify-end gap-2">
        <button type="button" onclick={close} class="h-11 rounded-xl px-4 text-[15px] text-ink-muted hover:bg-surface-alt">Discard</button>
        <button type="button" onclick={togglePause} class="h-11 rounded-xl border border-border-strong bg-surface px-4 text-[15px] hover:bg-surface-alt">
          {phase === "recording" ? "Pause" : "Resume"}
        </button>
        <button type="button" onclick={stop} class="h-11 rounded-xl bg-danger px-4 text-[15px] text-white hover:opacity-90">Stop</button>
      </div>
    {:else}
      <p class="mb-3 text-[15px] text-ink-muted">Recorded {fmt(elapsedMs)}. Listen back, then add it to transcribe.</p>
      <!-- svelte-ignore a11y_media_has_caption -->
      <audio controls src={reviewUrl} class="mb-5 w-full"></audio>
      <div class="flex justify-end gap-2">
        <button type="button" onclick={reset} class="h-11 rounded-xl px-4 text-[15px] text-ink-muted hover:bg-surface-alt">Discard</button>
        <button type="button" onclick={useRecording} class="h-11 rounded-xl bg-brand px-4 text-[15px] text-white hover:bg-brand-hover">Use recording</button>
      </div>
    {/if}

    {#if error}<p role="alert" class="mt-4 text-sm text-danger">{error}</p>{/if}
  </div>
</ModalScrim>
