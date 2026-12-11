<script lang="ts">
  import { fadeIn, slideFrom } from "$lib/motion";
  import { libraryState, openRecording } from "$lib/library.svelte";
  import { llmSettings } from "$lib/llm.svelte";
  import { viewport } from "$lib/session.svelte";
  import { openSettingsModal } from "$lib/settings.svelte";
  import { seekToSegment } from "$lib/waveform.svelte";
  import { describeApiError } from "$lib/apiError";

  let { open, onClose }: { open: boolean; onClose: () => void } = $props();

  interface Source {
    title: string;
    timestamp: string;
    text: string;
    recording_id: string;
    start: number;
  }
  interface Turn {
    id: number;
    question: string;
    answer: string;
    sources: Source[];
    note: string;
    error: string;
    pending: boolean;
  }

  interface IndexStatus {
    chunks: number;
    chunks_embedded: number;
    recordings_pending: number;
    embedding_model: string;
    semantic_available: boolean;
  }

  let turns = $state<Turn[]>([]);
  let question = $state("");
  let status = $state<IndexStatus | null>(null);
  let indexing = $state("");
  let indexError = $state("");
  let bodyEl: HTMLDivElement | undefined = $state();
  let nextId = 0;

  const busy = $derived(turns.some((t) => t.pending));

  async function loadStatus(): Promise<void> {
    try {
      const res = await fetch("/api/library/index");
      if (res.ok) status = await res.json();
    } catch {
      /* status is informational */
    }
  }

  $effect(() => {
    if (open) loadStatus();
  });

  $effect(() => {
    turns.length;
    turns.at(-1)?.pending;
    if (bodyEl) bodyEl.scrollTop = bodyEl.scrollHeight;
  });

  async function buildIndex(): Promise<void> {
    if (indexing) return;
    indexError = "";
    try {
      indexing = "Reading transcripts…";
      let res = await fetch("/api/library/index/rebuild", { method: "POST" });
      if (!res.ok) throw new Error(await describeApiError(res, "Could not build the index."));
      status = await res.json();
      if (llmSettings.embeddingModel.trim()) {
        // The server embeds a slice per call and reports what is left.
        for (let round = 0; round < 500; round++) {
          res = await fetch("/api/library/index/embed", { method: "POST" });
          if (!res.ok) throw new Error(await describeApiError(res, "Could not embed the transcripts."));
          const body = await res.json();
          status = body;
          if (!body.remaining || !body.embedded) break;
          indexing = `Embedding passages… ${body.remaining} left`;
        }
      }
    } catch (err) {
      indexError = err instanceof Error ? err.message : String(err);
    } finally {
      indexing = "";
      loadStatus();
    }
  }

  async function ask(e: SubmitEvent): Promise<void> {
    e.preventDefault();
    const q = question.trim();
    if (!q || busy) return;
    question = "";
    const turn: Turn = { id: nextId++, question: q, answer: "", sources: [], note: "", error: "", pending: true };
    turns.push(turn);
    const t = turns[turns.length - 1];
    try {
      const res = await fetch("/api/library/chat", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ question: q }),
      });
      if (!res.ok) throw new Error(await describeApiError(res, "The question could not be answered."));
      const body = await res.json();
      const notes: string[] = [];
      if (!body.used_semantic) notes.push("matched by keywords");
      if (body.pending) notes.push(`${body.pending} recording${body.pending === 1 ? "" : "s"} not indexed yet`);
      t.note = notes.join(" · ");
      if (body.no_matches) {
        t.answer = "Nothing in your library matches that question.";
      } else {
        t.answer = body.answer || "";
        t.sources = body.sources || [];
      }
    } catch (err) {
      t.error = err instanceof Error ? err.message : String(err);
    } finally {
      t.pending = false;
      loadStatus();
    }
  }

  async function jumpTo(src: Source): Promise<void> {
    const rec = libraryState.recordings.find((r) => r.id === src.recording_id);
    if (!rec) return;
    onClose();
    if (!(await openRecording(rec))) return;
    // The waveform loads after the transcript opens; wait for it to have a length.
    for (let i = 0; i < 40; i++) {
      const audio = document.querySelector("audio");
      if (audio && audio.duration > 0) break;
      await new Promise((r) => setTimeout(r, 125));
    }
    seekToSegment(src.start);
  }
</script>

{#if open}
  <div role="presentation" class="fixed inset-0 z-40 bg-ink/20" onclick={onClose} transition:fadeIn></div>
  <aside
    transition:slideFrom
    id="library-chat"
    aria-label="Ask your library"
    class="fixed inset-y-0 right-0 z-50 flex w-full {viewport.mobile ? '' : 'max-w-[460px]'} flex-col border-l border-border bg-surface shadow-2xl"
  >
    <div class="flex items-start justify-between gap-3 px-6 pt-6 pb-4">
      <div class="flex min-w-0 flex-col gap-1">
        <h2 class="text-lg font-bold">Ask your library</h2>
        <p class="text-[13px] leading-snug text-ink-muted">
          {#if llmSettings.modelName}
            Uses {llmSettings.modelName}. Answers cite the recordings they come from.
          {:else}
            No AI model is set up yet.
            <button type="button" onclick={() => openSettingsModal("ai")} class="text-brand underline">Set one up</button>
          {/if}
        </p>
      </div>
      <button type="button" onclick={onClose} aria-label="Close" class="flex h-10 w-10 shrink-0 items-center justify-center rounded-lg text-ink-muted transition hover:bg-surface-alt hover:text-ink">
        <svg class="h-[18px] w-[18px]" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18" /></svg>
      </button>
    </div>

    <div class="flex flex-col gap-2 border-b border-border px-6 pb-4 text-[13px] text-ink-muted">
      {#if status}
        <p>
          {#if status.chunks === 0}
            Nothing is indexed yet. Build the index to ask questions.
          {:else}
            {status.chunks} passage{status.chunks === 1 ? "" : "s"} indexed{status.semantic_available ? ", searched by meaning" : ", searched by keywords"}.
            {#if status.recordings_pending}{status.recordings_pending} recording{status.recordings_pending === 1 ? "" : "s"} still to index.{/if}
          {/if}
        </p>
      {/if}
      <button type="button" onclick={buildIndex} disabled={!!indexing} class="h-8 self-start rounded-lg border border-border-strong px-3 text-sm text-ink hover:bg-surface-alt disabled:cursor-wait disabled:opacity-60">
        {indexing || (status?.chunks ? "Update the index" : "Build the index")}
      </button>
      {#if indexError}<p role="alert" class="text-danger">{indexError}</p>{/if}
    </div>

    <div bind:this={bodyEl} class="flex flex-1 flex-col gap-5 overflow-y-auto px-6 py-5" aria-live="polite">
      {#if !turns.length}
        <p class="text-[15px] leading-relaxed text-ink-muted">Ask something that spans recordings, such as “What did we decide about the budget?”. Click a source to play that moment.</p>
      {/if}
      {#each turns as t (t.id)}
        <p class="max-w-[85%] self-end rounded-xl bg-ink px-3.5 py-2.5 text-[15px] leading-snug text-white">{t.question}</p>
        {#if t.pending}
          <span class="text-[13px] text-ink-muted">Searching your recordings…</span>
        {:else if t.error}
          <p class="text-[15px] text-danger">{t.error}</p>
        {:else}
          <div class="flex flex-col gap-2">
            <p class="font-serif text-base leading-[1.65] whitespace-pre-wrap">{t.answer}</p>
            {#if t.sources.length}
              <div class="flex flex-wrap gap-1.5">
                {#each t.sources as src, i (i)}
                  <button type="button" onclick={() => jumpTo(src)} title={src.text} class="h-8 max-w-full truncate rounded-lg border border-border-strong px-2.5 text-[13px] hover:border-brand hover:text-brand">
                    {src.title} · {src.timestamp}
                  </button>
                {/each}
              </div>
            {/if}
            {#if t.note}<span class="text-[12px] text-ink-muted">{t.note}</span>{/if}
          </div>
        {/if}
      {/each}
    </div>

    <form onsubmit={ask} class="flex gap-2 border-t border-border px-6 pt-4 pb-6">
      <label class="flex h-11 flex-1 items-center rounded-xl border border-border-strong px-3.5 focus-within:border-brand">
        <span class="sr-only">Your question</span>
        <input bind:value={question} placeholder="Ask across every recording" class="min-w-0 flex-1 bg-transparent text-[15px] outline-none placeholder:text-ink-muted" />
      </label>
      <button type="submit" disabled={busy} class="h-11 rounded-xl bg-brand px-4 text-[15px] text-white hover:bg-brand-hover disabled:opacity-60">Ask</button>
    </form>
  </aside>
{/if}
