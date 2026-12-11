import WaveSurfer from "wavesurfer.js";
import { transcriptState, setCurrentSegment } from "./transcript.svelte";

export const playerState = $state({
  ready: false,
  playing: false,
  duration: 0,
  currentTime: 0,
  speed: 1,
  loadError: false,
});

let ws: WaveSurfer | null = null;

export function createWaveform(container: HTMLElement, audioUrl: string): void {
  destroyWaveform();
  playerState.ready = false;
  playerState.loadError = false;
  playerState.playing = false;
  playerState.currentTime = 0;
  playerState.duration = 0;

  ws = WaveSurfer.create({
    container,
    waveColor: "#a9c0e8",
    progressColor: "#2961c5",
    height: 56,
    barWidth: 2,
    barGap: 1,
    barRadius: 2,
    cursorColor: "#1c2629",
    cursorWidth: 2,
    normalize: true,
  });

  ws.on("ready", () => {
    playerState.ready = true;
    playerState.duration = ws?.getDuration() || 0;
    ws?.setPlaybackRate(playerState.speed);
    if (transcriptState.audioUrl === audioUrl && transcriptState.startAt !== null) {
      const start = transcriptState.startAt;
      transcriptState.startAt = null;
      seekToSegment(start);
    }
  });
  ws.on("play", () => (playerState.playing = true));
  ws.on("pause", () => (playerState.playing = false));
  ws.on("finish", () => (playerState.playing = false));
  ws.on("timeupdate", (currentTime: number) => {
    playerState.currentTime = currentTime;
    const result = transcriptState.result;
    if (!result) return;
    const seg = result.segments.find((s) => currentTime >= s.start && currentTime < s.end);
    if (!seg || seg.id === transcriptState.currentSegmentId) return;
    setCurrentSegment(seg.id);
  });
  ws.on("error", () => {
    playerState.loadError = true;
  });

  ws.load(audioUrl);
}

export function destroyWaveform(): void {
  ws?.destroy();
  ws = null;
}

export function togglePlayPause(): void {
  ws?.playPause();
}

/** Whether a waveform is loaded, so playback shortcuts have something to act on. */
export function hasPlayer(): boolean {
  return !!ws && playerState.ready;
}

export function seekBy(seconds: number): void {
  if (!ws) return;
  const dur = ws.getDuration();
  ws.setTime(Math.min(Math.max(0, ws.getCurrentTime() + seconds), dur || 0));
}

export function setSpeed(rate: number): void {
  playerState.speed = rate;
  ws?.setPlaybackRate(rate);
}

export function seekToSegment(start: number): void {
  if (!ws) return;
  const dur = ws.getDuration();
  if (dur > 0) {
    ws.seekTo(Math.min(1, Math.max(0, start / dur)));
    void ws.play().catch(() => { /* The browser may require another click to play. */ });
  }
}
