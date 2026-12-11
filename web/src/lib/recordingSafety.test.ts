import { afterEach, expect, it, vi } from "vitest";
import { aiHubState, renderMarkdown, runAnalysis } from "./aiHub.svelte";
import { libraryState, openCitation, toggleCardSelection, showSearchResultsInLibrary, type Recording } from "./library.svelte";
import { acquireMicrophone } from "./microphone";
import { transcriptState, renameSpeaker } from "./transcript.svelte";

const recording = (id: string): Recording => ({
  id, filename: id, tags: [], file_path: id, status: "done", alias: null, duration: 0, folder_id: null, created_at: 0,
});
afterEach(() => vi.unstubAllGlobals());

it.each([{ hits: [] }, { hits: ["B"] }])("discards hidden selections after searching: $hits", async ({ hits }) => {
  vi.stubGlobal("fetch", async (url: string) => ({
    ok: true, json: async () => url.startsWith("/api/search") ? hits.map(recording_id => ({ recording_id }))
      : url === "/api/recordings/B" ? recording("B") : [],
  }));
  libraryState.recordings = [recording("A"), recording("B")];
  toggleCardSelection("A", true);
  await showSearchResultsInLibrary("needle");
  expect([...libraryState.selectedIds]).toEqual([]);
  expect(libraryState.lastSelectedIdx).toBeNull();
});

it("merges renamed speaker controls as well as their segments", async () => {
  vi.stubGlobal("fetch", async () => ({ ok: true }));
  transcriptState.recordingId = "rec";
  transcriptState.result = { duration: 1, num_segments: 1, speakers: ["Alice", "Bob"], segments: [{ id: 0, text: "Hi", start: 0, end: 1, speaker: "Bob" }] };
  await renameSpeaker("Bob", "Alice");
  expect(transcriptState.result.speakers).toEqual(["Alice"]);
  expect(transcriptState.result.segments[0].speaker).toBe("Alice");
});

it("displays formatted analysis without loading remote illustrations", () => {
  const doc = document.createElement("template");
  doc.innerHTML = renderMarkdown("**Summary**\n\n![illustration](https://example.invalid/art)");
  expect(doc.content.querySelector("strong")?.textContent).toBe("Summary");
  expect(doc.content.querySelector("img")).toBeNull();
});

it("stops every track when permission arrives after closing the recorder", async () => {
  const tracks = [{ stop: vi.fn() }, { stop: vi.fn() }];
  let grant!: () => void;
  vi.stubGlobal("navigator", { mediaDevices: { getUserMedia: () => new Promise(resolve => {
    grant = () => resolve({ getTracks: () => tracks });
  }) } });
  const request = new AbortController();
  const pending = acquireMicrophone(request.signal);
  request.abort();
  grant();
  expect(await pending).toBeNull();
  for (const track of tracks) expect(track.stop).toHaveBeenCalledOnce();
});

it("opens an off-screen citation and retains its timestamp for the player", async () => {
  libraryState.recordings = [recording("A")];
  vi.stubGlobal("URL", class extends URL { static createObjectURL() { return "blob:B"; } });
  vi.stubGlobal("fetch", async (url: string) => ({
    ok: true, blob: async () => new Blob(), json: async () => url.endsWith("/transcript")
      ? { json_data: { duration: 80, num_segments: 0, segments: [], speakers: [] } } : recording("B"),
  }));
  expect(await openCitation("B", 42)).toBe(true);
  expect(transcriptState.recordingId).toBe("B");
  expect(transcriptState.startAt).toBe(42);
});

it("routes late AI completions to their original recording", async () => {
  class Stream {
    static instances: Stream[] = [];
    onmessage?: (event: { data: string }) => void;
    constructor() { Stream.instances.push(this); }
    close() {}
  }
  vi.stubGlobal("EventSource", Stream);
  vi.stubGlobal("fetch", async (url: string, init?: RequestInit) => ({
    ok: true, json: async () => init?.method === "POST" ? { job_id: url } : [],
  }));
  aiHubState.chats = {};
  transcriptState.recordingId = "A";
  await runAnalysis();
  transcriptState.recordingId = "B";
  await runAnalysis();
  Stream.instances[0].onmessage?.({ data: JSON.stringify({ status: "done", data: { result_text: "A only" } }) });
  expect(aiHubState.chats.A.messages.at(-1)?.html).toContain("A only");
  expect(aiHubState.chats.B.messages.at(-1)?.html).toBe("");
  expect(aiHubState.chats.B.jobId).toBeTruthy();
  Stream.instances[1].onmessage?.({ data: JSON.stringify({ status: "cancelled" }) });
});
