import DOMPurify from "dompurify";
import { Marked } from "marked";
import { clientLog } from "./consoleLog.svelte";
import { reloadCurrentRecording, transcriptState } from "./transcript.svelte";

export type AnalysisType = "summary" | "action_items" | "translate" | "custom";
export interface AiMessage {
  id: number;
  role: "user" | "assistant";
  html: string;
  spinner?: string;
}
export interface SavedAnalysis {
  id: string;
  analysis_type: AnalysisType;
  result_text: string;
  target_language?: string | null;
  model_name?: string | null;
  status: string;
  created_at: number;
  auto_generated?: boolean;
}
interface RecordingChat {
  messages: AiMessage[];
  saved: SavedAnalysis[];
  starting: boolean;
  jobId: string | null;
}
export const ANALYSIS_LABELS: Record<AnalysisType, string> = {
  summary: "Summary", action_items: "Action items", translate: "Translation", custom: "Answer",
};
export const aiHubState = $state({
  chats: {} as Record<string, RecordingChat>,
  open: false,
  analyzeType: "summary" as AnalysisType,
  targetLanguage: "",
  customPrompt: "",
  outputLanguage: "",
  translateFormOpen: false,
});
function chatFor(id: string): RecordingChat {
  if (!aiHubState.chats[id]) {
    aiHubState.chats[id] = { messages: [], saved: [], starting: false, jobId: null };
  }
  return aiHubState.chats[id];
}

export function readableResult(type: string, text: string): string {
  return type === "translate" ? text.replace(/^\s*\[\d+\]\s?/gm, "") : text;
}
function escHtml(s: string): string {
  return s.replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;").replace(/"/g, "&quot;");
}
function plainLines(text: string): string {
  return escHtml(text).replace(/\n/g, "<br>");
}
// Don't even create image elements in the intermediate HTML: a result can be read offline.
const markdown = new Marked({ renderer: { image: ({ text }) => escHtml(text) } });

/** Analysis output may contain transcript or model-provided markup. Permit formatting, not active content. */
export function renderMarkdown(text: string): string {
  return DOMPurify.sanitize(markdown.parse(escHtml(text)) as string, {
    ALLOWED_TAGS: ["p", "br", "em", "strong", "del", "blockquote", "pre", "code", "ul", "ol", "li", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "table", "thead", "tbody", "tr", "th", "td", "a"],
    ALLOWED_ATTR: ["href"], ALLOWED_URI_REGEXP: /^https?:\/\//i,
    ALLOW_DATA_ATTR: false, ALLOW_ARIA_ATTR: false,
  });
}
export function toggleHub(): void {
  aiHubState.open = !aiHubState.open;
  if (aiHubState.open) clientLog("AI Assistant opened");
}
export function openTranslate(): void {
  if (!aiHubState.open) toggleHub();
  aiHubState.translateFormOpen = true;
}
export function closeHub(): void { aiHubState.open = false; }
export function setAnalyzeType(type: AnalysisType): void { aiHubState.analyzeType = type; }

let nextMessageId = 0;
const streams = new Map<string, { source: EventSource; message: AiMessage }>();
export async function runAnalysis(): Promise<void> {
  const recId = transcriptState.recordingId;
  if (!recId) return;
  const chat = chatFor(recId);
  if (chat.starting || chat.jobId) return;
  const type = aiHubState.analyzeType;
  const language = aiHubState.targetLanguage.trim() || "English";
  const prompt = aiHubState.customPrompt.trim();
  const label = type === "custom" ? prompt || "Question" : type === "translate" ? `Translate into ${language}` : ANALYSIS_LABELS[type];
  chat.messages.push({ id: ++nextMessageId, role: "user", html: escHtml(label) });
  chat.messages.push({ id: ++nextMessageId, role: "assistant", html: "", spinner: "Analyzing…" });
  const message = chat.messages[chat.messages.length - 1];
  chat.starting = true;
  try {
    const fd = new FormData();
    fd.append("analysis_type", type);
    if (type === "translate") fd.append("target_language", language);
    if (type === "custom") {
      if (!prompt) throw new Error("Enter a custom prompt first.");
      fd.append("custom_prompt", prompt);
    }
    if (aiHubState.outputLanguage.trim()) fd.append("output_language", aiHubState.outputLanguage.trim());
    const res = await fetch(`/api/recordings/${recId}/analyses`, { method: "POST", body: fd });
    if (!res.ok) throw new Error((await res.json().catch(() => ({}))).detail || "Failed");
    const { job_id } = await res.json();
    connectAnalysisSSE(job_id, recId, type, chat, message);
  } catch (err) {
    message.html = `Error: ${escHtml((err as Error).message)}`;
    message.spinner = undefined;
  } finally {
    chat.starting = false;
  }
}

function connectAnalysisSSE(jobId: string, recId: string, type: AnalysisType, chat: RecordingChat, msg: AiMessage): void {
  const source = new EventSource(`/api/jobs/${jobId}/stream`);
  streams.set(jobId, { source, message: msg });
  chat.jobId = jobId;
  let raw = "";
  const formatted = () => type === "translate" ? plainLines(readableResult(type, raw)) : renderMarkdown(raw);
  const finish = () => {
    source.close();
    streams.delete(jobId);
    chat.jobId = null;
    msg.spinner = undefined;
  };
  source.onmessage = (e) => {
    if (chat.jobId !== jobId) return;
    let data;
    try { data = JSON.parse(e.data); } catch { return; }
    if (data.status === "streaming" && data.data?.chunk) {
      raw += data.data.chunk;
      msg.html = plainLines(readableResult(type, raw));
      msg.spinner = type === "translate" ? "Translating…" : "Generating…";
    } else if (data.status === "done") {
      finish();
      if (typeof data.data?.result_text === "string") raw = data.data.result_text;
      msg.html = formatted();
      if (type === "translate") {
        const matched = data.data?.lines_matched;
        const total = data.data?.lines_total;
        const note = Number.isInteger(matched) && Number.isInteger(total)
          ? `Translation saved. Matched ${matched} of ${total} transcript lines.` : "Translation saved.";
        msg.html += `<p>${escHtml(note)}</p>`;
        if (matched && recId === transcriptState.recordingId) void reloadCurrentRecording();
      }
      clientLog("AI analysis complete");
      void loadPastCount(recId);
    } else if (data.status === "cancelled" || data.status === "error") {
      finish();
      msg.html = data.status === "error" ? `Error: ${escHtml(String(data.message || "unknown"))}` : formatted() || "Cancelled";
    }
  };
  source.onerror = () => {
    if (chat.jobId !== jobId) return;
    finish();
    msg.html = formatted() || "Connection lost";
  };
}
export function stopAnalysis(): void {
  const chat = aiHubState.chats[transcriptState.recordingId || ""];
  const jobId = chat?.jobId;
  if (!jobId) return;
  const stream = streams.get(jobId);
  if (stream) {
    stream.source.close();
    stream.message.spinner = undefined;
    if (!stream.message.html) stream.message.html = "Cancelled";
    streams.delete(jobId);
  }
  chat.jobId = null;
  void fetch(`/api/jobs/${jobId}/cancel`, { method: "POST" }).catch(() => {});
}
export async function loadPastCount(recordingId: string): Promise<void> {
  try {
    const res = await fetch(`/api/recordings/${recordingId}/analyses`);
    if (!res.ok) return;
    const analyses: SavedAnalysis[] = await res.json();
    const chat = chatFor(recordingId);
    chat.saved = analyses.filter((a) => a.status === "done" || a.result_text);
  } catch { /* offline */ }
}
export async function deleteSavedAnalysis(recordingId: string, analysisId: string): Promise<boolean> {
  try {
    const res = await fetch(`/api/recordings/${recordingId}/analyses/${analysisId}`, { method: "DELETE" });
    if (!res.ok) return false;
    const chat = chatFor(recordingId);
    chat.saved = chat.saved.filter((a) => a.id !== analysisId);
    return true;
  } catch { return false; }
}
