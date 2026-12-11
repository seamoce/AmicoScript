import { describeApiError } from "./apiError";
import { clientLog } from "./consoleLog.svelte";

export interface LlmProvider {
  id: string;
  label: string;
  notes?: string;
  docs_url?: string;
  api_key?: "required" | "optional" | "none";
  key_hint?: string;
  cloud?: boolean;
  base_url?: string;
  supports_pull?: boolean;
}

export interface DetectedServer {
  label: string;
  base_url: string;
  provider: string;
  model_count?: number;
  needs_api_key?: boolean;
  models?: { id: string }[];
}

export const llmCatalog = $state({
  providers: [] as LlmProvider[],
  inContainer: false,
  containerHost: "",
});

export const llmSettings = $state({
  baseUrl: "",
  modelName: "",
  apiKey: "",
  apiKeyMasked: false,
  // Whether the server holds a key: clearing a half-typed replacement falls back to it.
  apiKeySaved: false,
  contextTokens: "",
  embeddingModel: "",
  provider: "",
  allowCloud: false,
  urlNote: "",
  testStatus: "",
  testTone: "info" as "info" | "ok" | "error",
});

export const modelsBrowser = $state({
  open: false,
  installed: [] as { id: string }[],
  pulling: {} as Record<string, "pulling" | "ok" | "error">,
  // Live download state per model: Ollama's status text and bytes so far.
  progress: {} as Record<string, { status: string; completed: number; total: number; error?: string }>,
});

export interface CatalogModel {
  id: string;
  label: string;
  size: string;
  note: string;
}

// Ollama tags checked on ollama.com in December 2026. Ordered small to large,
// so the first entry that fits the machine is a sensible pick.
const CHAT_MODELS: CatalogModel[] = [
  { id: "llama3.2:3b", label: "Llama 3.2 3B", size: "2.0 GB", note: "Smallest. For older laptops" },
  { id: "phi4-mini", label: "Phi-4 mini 3.8B", size: "2.5 GB", note: "Small and quick" },
  { id: "qwen3.5:4b", label: "Qwen 3.5 4B", size: "3.4 GB", note: "Best small model. Fits 8 GB RAM" },
  { id: "gemma4:e4b", label: "Gemma 4 E4B", size: "6.6 GB", note: "Good multilingual summaries" },
  { id: "qwen3.5:9b", label: "Qwen 3.5 9B", size: "6.6 GB", note: "Balanced. 16 GB RAM" },
  { id: "gemma4:12b", label: "Gemma 4 12B", size: "7.7 GB", note: "Recommended for long transcripts" },
  { id: "gpt-oss:20b", label: "gpt-oss 20B", size: "14 GB", note: "Strong reasoning. 24 GB RAM" },
  { id: "gemma4:26b", label: "Gemma 4 26B", size: "16 GB", note: "High quality. 32 GB RAM" },
  { id: "qwen3.5:27b", label: "Qwen 3.5 27B", size: "17 GB", note: "High quality. 32 GB RAM" },
];

// For "Ask your library": finds passages by meaning. Set as the embedding model, not the chat model.
const EMBEDDING_MODELS: CatalogModel[] = [
  { id: "nomic-embed-text", label: "Nomic Embed Text", size: "274 MB", note: "Small, English-first" },
  { id: "qwen3-embedding:0.6b", label: "Qwen3 Embedding 0.6B", size: "639 MB", note: "Multilingual, long passages" },
  { id: "embeddinggemma", label: "EmbeddingGemma 300M", size: "622 MB", note: "Multilingual" },
];

export function popularModels(): CatalogModel[] {
  return CHAT_MODELS;
}

export function embeddingModels(): CatalogModel[] {
  return EMBEDDING_MODELS;
}

export function getProvider(id: string): LlmProvider | null {
  return llmCatalog.providers.find((p) => p.id === id) || null;
}

export async function loadProviderCatalog(): Promise<void> {
  try {
    const res = await fetch("/api/llm/providers");
    if (!res.ok) return;
    const body = await res.json();
    llmCatalog.providers = body.providers || [];
    llmCatalog.inContainer = !!body.in_container;
    llmCatalog.containerHost = body.container_host || "";
  } catch {
    /* server not reachable; the plain URL field still works */
  }
}

export function providerNotes(provider: LlmProvider): string {
  let notes = provider.notes || "";
  if (llmCatalog.inContainer && !provider.cloud) {
    notes +=
      ` AmicoScript is running in a container, so a server on your machine is ` +
      `reached at ${llmCatalog.containerHost} — addresses you type as localhost are ` +
      `converted automatically.`;
  }
  return notes.trim();
}

export function applyProvider(providerId: string, { fillUrl = false }: { fillUrl?: boolean } = {}): void {
  const provider = getProvider(providerId);
  if (!provider) return;
  llmSettings.provider = provider.id;
  if (fillUrl && provider.base_url) llmSettings.baseUrl = provider.base_url;
}

export async function detectServers(): Promise<{ servers: DetectedServer[]; status: string; tone: "ok" | "error" }> {
  try {
    const res = await fetch("/api/llm/detect");
    const body = await res.json();
    const servers: DetectedServer[] = body.servers || [];
    if (!servers.length) {
      return {
        servers: [],
        tone: "error",
        status: `Nothing answered on ${(body.scanned || []).length} addresses. Start Ollama, LM Studio or Unsloth Studio and scan again, or enter an address by hand.`,
      };
    }
    clientLog(`LLM scan found: ${servers.map((s) => s.label).join(", ")}`);
    return { servers, tone: "ok", status: `Found ${servers.length} server${servers.length > 1 ? "s" : ""}.` };
  } catch (err) {
    return { servers: [], tone: "error", status: `Scan failed: ${(err as Error).message}` };
  }
}

export function useServer(server: DetectedServer): void {
  applyProvider(server.provider);
  llmSettings.baseUrl = server.base_url;
  if (!llmSettings.modelName && server.models?.length) {
    llmSettings.modelName = server.models[0].id;
  }
  window.dispatchEvent(new CustomEvent("amicoscript:llm-config-changed"));
}

export async function saveLlmSettings(): Promise<void> {
  const fd = new FormData();
  const baseUrl = llmSettings.baseUrl.trim();
  const model = llmSettings.modelName.trim();
  fd.append("llm_base_url", baseUrl);
  fd.append("llm_model_name", model);
  fd.append("llm_api_key", llmSettings.apiKeyMasked ? "__unchanged__" : llmSettings.apiKey);
  if (llmSettings.contextTokens.trim()) fd.append("llm_context_tokens", llmSettings.contextTokens.trim());
  fd.append("llm_embedding_model", llmSettings.embeddingModel.trim());
  fd.append("llm_provider", llmSettings.provider);
  fd.append("llm_allow_cloud", String(llmSettings.allowCloud));

  clientLog(`LLM settings saved: url=${baseUrl || "(provider default)"}, model=${model || "(none)"}`);
  try {
    const res = await fetch("/api/llm/settings", { method: "POST", body: fd });
    const body = await res.json().catch(() => ({}));
    if (!res.ok) {
      llmSettings.urlNote = body.detail || "Could not save these settings.";
      return;
    }
    if (body.llm_base_url) llmSettings.baseUrl = body.llm_base_url;
    llmSettings.urlNote = body.note ? `Adjusted: ${body.note}.` : "";
  } catch {
    /* offline; the value stays in the form */
  }
}

export async function loadLlmSettingsFromServer(): Promise<boolean> {
  try {
    const res = await fetch("/api/llm/settings");
    if (!res.ok) return false;
    const cfg = await res.json();
    if (cfg.llm_base_url) llmSettings.baseUrl = cfg.llm_base_url;
    if (cfg.llm_model_name) llmSettings.modelName = cfg.llm_model_name;
    // The server never sends a saved key back, only whether one exists.
    llmSettings.apiKey = "";
    llmSettings.apiKeyMasked = !!cfg.llm_api_key_set;
    llmSettings.apiKeySaved = !!cfg.llm_api_key_set;
    if (cfg.llm_context_tokens) llmSettings.contextTokens = String(cfg.llm_context_tokens);
    if (cfg.llm_embedding_model) llmSettings.embeddingModel = cfg.llm_embedding_model;

    await loadProviderCatalog();
    applyProvider(cfg.llm_provider);
    llmSettings.allowCloud = !!cfg.llm_allow_cloud;
    return !!cfg.llm_model_name;
  } catch {
    /* server not available */
  }
  return false;
}

export async function refreshModelsBrowser(): Promise<void> {
  try {
    await saveLlmSettings();
    const res = await fetch("/api/llm/models");
    modelsBrowser.installed = res.ok ? await res.json() : [];
  } catch {
    modelsBrowser.installed = [];
  }
}

export async function openModelsBrowser(): Promise<void> {
  modelsBrowser.open = true;
  await refreshModelsBrowser();
}

export function selectLlmModel(modelId: string): void {
  llmSettings.modelName = modelId;
  modelsBrowser.open = false;
  clientLog(`LLM model selected: ${modelId}`);
  saveLlmSettings();
}

/** Downloads a model through Ollama, streaming its progress into modelsBrowser.progress. */
export async function pullLlmModel(modelId: string, use: "chat" | "embedding" = "chat"): Promise<void> {
  if (modelsBrowser.pulling[modelId] === "pulling") return;
  modelsBrowser.pulling[modelId] = "pulling";
  modelsBrowser.progress[modelId] = { status: "Starting download", completed: 0, total: 0 };
  clientLog(`Pulling LLM model: ${modelId}`);
  try {
    const res = await fetch("/api/llm/models/pull", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ model_name: modelId, stream: true }),
    });
    if (!res.ok || !res.body) throw new Error(await describeApiError(res, "The download could not start."));
    const reader = res.body.getReader();
    const decoder = new TextDecoder();
    let buffer = "";
    let finished = false;
    for (;;) {
      const { done, value } = await reader.read();
      if (done) break;
      buffer += decoder.decode(value, { stream: true });
      let nl: number;
      while ((nl = buffer.indexOf("\n")) >= 0) {
        const line = buffer.slice(0, nl).trim();
        buffer = buffer.slice(nl + 1);
        if (!line) continue;
        let msg: { status?: string; total?: number; completed?: number; error?: string };
        try {
          msg = JSON.parse(line);
        } catch {
          continue;
        }
        if (msg.error) throw new Error(msg.error);
        const p = modelsBrowser.progress[modelId];
        // Ollama reports each layer separately; follow the biggest one, which is the model itself.
        if (msg.total && msg.total >= p.total) {
          p.total = msg.total;
          p.completed = msg.completed || 0;
        }
        p.status = msg.status || p.status;
        if (msg.status === "success") finished = true;
      }
    }
    if (!finished) throw new Error("The download stopped before it finished.");
    clientLog(`Model pull complete: ${modelId}`);
    modelsBrowser.pulling[modelId] = "ok";
    delete modelsBrowser.progress[modelId];
    if (use === "embedding") {
      llmSettings.embeddingModel = modelId;
      await saveLlmSettings();
    } else {
      selectLlmModel(modelId);
    }
    await refreshModelsBrowser();
  } catch (err) {
    const message = (err as Error).message;
    clientLog(`Model pull failed: ${message}`, "ERROR");
    modelsBrowser.pulling[modelId] = "error";
    modelsBrowser.progress[modelId] = { status: "Failed", completed: 0, total: 0, error: message };
    setTimeout(() => {
      delete modelsBrowser.pulling[modelId];
      delete modelsBrowser.progress[modelId];
    }, 8000);
  }
}

export async function autoTestLlmConnection(): Promise<void> {
  try {
    const res = await fetch("/api/llm/test-connection", { method: "POST" });
    const data = await res.json();
    if (data.ok) {
      llmSettings.testTone = "ok";
      llmSettings.testStatus = "● LLM connected";
    } else {
      llmSettings.testTone = "info";
      llmSettings.testStatus = "● " + (data.error || "LLM not reachable");
    }
  } catch {
    llmSettings.testTone = "info";
    llmSettings.testStatus = "● LLM status unknown";
  }
}

export async function testLlmConnection(): Promise<void> {
  llmSettings.testStatus = "";
  try {
    await saveLlmSettings();
    const res = await fetch("/api/llm/test-connection", { method: "POST" });
    const data = await res.json();
    if (data.ok) {
      llmSettings.testTone = "ok";
      llmSettings.testStatus = data.model_info || "Connected ✓";
    } else {
      llmSettings.testTone = "error";
      llmSettings.testStatus = data.error || "Connection failed";
    }
  } catch (err) {
    llmSettings.testTone = "error";
    llmSettings.testStatus = (err as Error).message;
  }
}

// --- benchmark ---------------------------------------------------------------

export interface BenchmarkResult {
  model: string;
  error?: string;
  load_time_s?: number;
  transcribe_time_s?: number;
  elapsed_s?: number;
  rtf?: number;
}

export interface BenchmarkData {
  date: string;
  system: {
    cpu?: string;
    cpu_cores?: number;
    ram_gb?: number;
    cuda?: boolean;
    gpu?: string;
    os?: string;
    arch?: string;
  };
  results: BenchmarkResult[];
  total_elapsed_s?: number;
  reference_audio?: string;
}

export const benchmarkState = $state({
  running: false,
  status: "",
  data: null as BenchmarkData | null,
});

export async function runBenchmark(): Promise<void> {
  benchmarkState.running = true;
  benchmarkState.status = "Downloading reference audio and running tiny → small → medium…";
  benchmarkState.data = null;
  clientLog("Benchmark started");
  try {
    const resp = await fetch("/api/benchmark/run", {
      method: "POST",
      signal: AbortSignal.timeout ? AbortSignal.timeout(300000) : undefined,
    });
    if (!resp.ok) {
      const err = await resp.json().catch(() => ({ detail: resp.statusText }));
      throw new Error(err.detail || resp.statusText);
    }
    benchmarkState.data = await resp.json();
    clientLog("Benchmark complete");
  } catch (e) {
    benchmarkState.status = "Error: " + (e as Error).message;
    clientLog("Benchmark error: " + (e as Error).message, "ERROR");
  } finally {
    benchmarkState.running = false;
  }
}

export function shareBenchmarkUrl(): string | null {
  const d = benchmarkState.data;
  if (!d) return null;
  const s = d.system || {};
  const gpuLine = s.cuda ? s.gpu || "GPU (CUDA)" : "CPU only";
  const machineLabel = `${s.cpu || "unknown"} / ${gpuLine}`;

  const tableRows = (d.results || [])
    .map((r) => (r.error ? `| ${r.model} | — | — | — | error |` : `| ${r.model} | ${r.load_time_s}s | ${r.transcribe_time_s}s | ${r.elapsed_s}s | ${r.rtf}x |`))
    .join("\n");

  const body = [
    `## Benchmark Results`,
    ``,
    `**Date:** ${d.date}`,
    `**OS:** ${s.os || "—"} (${s.arch || "—"})`,
    `**CPU:** ${s.cpu || "—"}`,
    `**Cores:** ${s.cpu_cores || "—"}`,
    `**RAM:** ${s.ram_gb != null ? s.ram_gb + " GB" : "—"}`,
    `**GPU:** ${gpuLine}`,
    `**Reference audio:** ${d.reference_audio || "jfk.flac"}`,
    ``,
    `| Model | Load | Inference | Elapsed | RTF |`,
    `|-------|------|-----------|---------|-----|`,
    tableRows,
    ``,
    d.total_elapsed_s != null ? `**Total benchmark time:** ${d.total_elapsed_s}s` : "",
    `> RTF < 1.0 = faster than real-time`,
    ``,
    `<!-- benchmark-data`,
    JSON.stringify(d),
    `-->`,
  ].join("\n");

  const title = encodeURIComponent(`[Benchmark] ${machineLabel} — ${d.date}`);
  const bodyEnc = encodeURIComponent(body);
  return `https://github.com/seamoce/AmicoScript/issues/new?labels=benchmark-result&title=${title}&body=${bodyEnc}`;
}
