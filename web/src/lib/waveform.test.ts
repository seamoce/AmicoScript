import { expect, it, vi } from "vitest";
import { transcriptState } from "./transcript.svelte";
import { createWaveform, destroyWaveform } from "./waveform.svelte";

const player = vi.hoisted(() => ({
  on: vi.fn(), load: vi.fn(), destroy: vi.fn(), getDuration: () => 80,
  setPlaybackRate: vi.fn(), seekTo: vi.fn(), play: vi.fn(async () => {}),
}));
vi.mock("wavesurfer.js", () => ({ default: { create: () => player } }));

it("waits for the cited audio to be ready and seeks only once", () => {
  transcriptState.audioUrl = "blob:citation";
  transcriptState.startAt = 20;
  createWaveform(document.createElement("div"), "blob:citation");
  expect(player.seekTo).not.toHaveBeenCalled();
  const ready = player.on.mock.calls.find(([event]) => event === "ready")![1];
  ready();
  ready();
  expect(player.seekTo.mock.calls).toEqual([[0.25]]);
  expect(player.play).toHaveBeenCalledOnce();
  destroyWaveform();
});
