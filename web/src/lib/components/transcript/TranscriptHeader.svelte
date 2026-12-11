<script lang="ts">
  import { pop } from "$lib/motion";
  import { transcriptState, fmtDur, setRecordingFolder, toggleRecordingTag, clearTranslations } from "$lib/transcript.svelte";
  import { foldersState, visibleFolders, selectFolder, fetchFolders, folderPath } from "$lib/folders.svelte";
  import Breadcrumbs, { type Crumb } from "../shell/Breadcrumbs.svelte";
  import { tagsState, fetchTags, createTag } from "$lib/tags.svelte";
  import { fetchLibrary, saveAlias } from "$lib/library.svelte";
  import { aiHubState, toggleHub, openTranslate } from "$lib/aiHub.svelte";
  import { PALETTE } from "$lib/palette";
  import { describeApiError } from "$lib/apiError";

  const EXPORT_FORMATS: { fmt: string; label: string }[] = [
    { fmt: "txt", label: "Plain text (.txt)" },
    { fmt: "md", label: "Markdown (.md)" },
    { fmt: "srt", label: "Subtitles (.srt)" },
    { fmt: "vtt", label: "Web subtitles (.vtt)" },
    { fmt: "csv", label: "Spreadsheet (.csv)" },
    { fmt: "json", label: "Data (.json)" },
  ];

  const rec = $derived(transcriptState.currentRecording);
  const result = $derived(transcriptState.result);
  const title = $derived(rec?.alias || result?.filename || rec?.filename || "Transcript");
  const folder = $derived(rec?.folder_id ? foldersState.folders.find((f) => f.id === rec.folder_id) : null);
  // Library › folder › subfolder › this recording.
  const crumbs = $derived.by((): Crumb[] => [
    { label: "Library", onclick: () => selectFolder(null) },
    ...folderPath(rec?.folder_id).map((f) => ({ label: f.name, onclick: () => selectFolder(f.id) })),
    { label: title },
  ]);
  const model = $derived(String((rec?.transcription_options as Record<string, unknown> | undefined)?.model || ""));
  const recorded = $derived(rec?.created_at ? new Date(rec.created_at * 1000).toLocaleDateString(undefined, { day: "numeric", month: "short", year: "numeric" }) : "");
  const assigned = $derived(new Set((rec?.tags || []).map((t) => t.id)));
  const hasTranslations = $derived(!!result?.segments.some((seg) => seg.translation));

  let open = $state<"tags" | "export" | "more" | null>(null);
  let renaming = $state(false);
  let titleDraft = $state("");
  let newTag = $state("");
  let wikilinks = $state(false);

  function toggle(which: "tags" | "export" | "more"): void {
    open = open === which ? null : which;
  }

  function startRename(): void {
    titleDraft = title;
    renaming = true;
  }

  async function commitRename(): Promise<void> {
    const recId = transcriptState.recordingId;
    renaming = false;
    if (!recId || !titleDraft.trim() || titleDraft.trim() === title) return;
    await saveAlias(recId, titleDraft);
    if (transcriptState.currentRecording) transcriptState.currentRecording.alias = titleDraft.trim();
  }

  async function onTagToggle(tagId: string, add: boolean): Promise<void> {
    const tag = tagsState.tags.find((t) => t.id === tagId);
    await toggleRecordingTag(tagId, add, tag);
    fetchTags();
    fetchLibrary();
  }

  async function onCreateTag(e: SubmitEvent): Promise<void> {
    e.preventDefault();
    const name = newTag.trim();
    if (!name) return;
    const existing = tagsState.tags.find((t) => t.name.toLowerCase() === name.toLowerCase());
    if (!existing) {
      try {
        await createTag(name, PALETTE[tagsState.tags.length % PALETTE.length]);
      } catch {
        return;
      }
    }
    const tag = tagsState.tags.find((t) => t.name.toLowerCase() === name.toLowerCase());
    if (tag && !assigned.has(tag.id)) await onTagToggle(tag.id, true);
    newTag = "";
  }

  let suggesting = $state(false);
  let suggestions = $state<{ name: string; tag_id: string | null }[] | null>(null);
  let suggestError = $state("");

  async function onSuggestTags(): Promise<void> {
    const recId = transcriptState.recordingId;
    if (!recId || suggesting) return;
    suggesting = true;
    suggestError = "";
    suggestions = null;
    try {
      const res = await fetch(`/api/recordings/${recId}/suggest-tags`, { method: "POST" });
      if (!res.ok) throw new Error(await describeApiError(res, "Could not suggest tags."));
      suggestions = (await res.json()).suggestions || [];
      if (!suggestions?.length) suggestError = "No new tags to suggest for this recording.";
    } catch (err) {
      suggestError = err instanceof Error ? err.message : String(err);
    } finally {
      suggesting = false;
    }
  }

  async function applySuggestion(s: { name: string; tag_id: string | null }): Promise<void> {
    let tagId = s.tag_id || tagsState.tags.find((t) => t.name.toLowerCase() === s.name.toLowerCase())?.id;
    try {
      if (!tagId) {
        await createTag(s.name, PALETTE[tagsState.tags.length % PALETTE.length]);
        tagId = tagsState.tags.find((t) => t.name.toLowerCase() === s.name.toLowerCase())?.id;
      }
      if (tagId && !assigned.has(tagId)) await onTagToggle(tagId, true);
      suggestions = (suggestions || []).filter((x) => x !== s);
    } catch (err) {
      suggestError = err instanceof Error ? err.message : String(err);
    }
  }

  async function onExport(fmt: string): Promise<void> {
    open = null;
    const recId = transcriptState.recordingId;
    if (!recId) return;
    const baseName = title.replace(/\.[^.]+$/, "");
    let url = `/api/recordings/${recId}/export/${fmt}`;
    if (fmt === "md" && wikilinks) url += "?wikilinks=true";
    try {
      const res = await fetch(url);
      if (!res.ok) throw new Error(await res.text());
      const blobUrl = URL.createObjectURL(await res.blob());
      const a = document.createElement("a");
      a.href = blobUrl;
      a.download = `${baseName}.${fmt}`;
      a.click();
      URL.revokeObjectURL(blobUrl);
    } catch (err) {
      transcriptState.errorMessage = `Export failed: ${(err as Error).message}`;
    }
  }

  async function onFolderChange(e: Event): Promise<void> {
    await setRecordingFolder((e.target as HTMLSelectElement).value);
    fetchFolders();
    fetchLibrary();
  }
</script>

<header class="flex flex-col gap-4">
  <div class="flex flex-wrap items-end justify-between gap-4">
    <div class="flex min-w-0 flex-col gap-2">
      <Breadcrumbs items={crumbs} />
      {#if renaming}
        <form
          class="flex flex-wrap gap-2"
          onsubmit={(e) => {
            e.preventDefault();
            commitRename();
          }}
        >
          <label class="sr-only" for="title-input">Name</label>
          <!-- svelte-ignore a11y_autofocus -->
          <input id="title-input" bind:value={titleDraft} autofocus onkeydown={(e) => e.key === "Escape" && (renaming = false)} class="h-12 min-w-0 flex-1 rounded-xl border-2 border-brand px-3 text-2xl font-bold outline-none" />
          <button type="submit" class="h-12 rounded-xl bg-brand px-4 text-[15px] text-white">Save</button>
          <button type="button" onclick={() => (renaming = false)} class="h-12 rounded-xl px-3 text-[15px] text-ink-muted">Cancel</button>
        </form>
      {:else}
        <h1 class="text-[32px] leading-tight font-bold tracking-tight break-words">
          {title}
          {#if transcriptState.recordingId}
            <button type="button" onclick={startRename} class="ml-1 align-middle text-sm font-normal tracking-normal text-ink-muted transition hover:text-brand">Rename</button>
          {/if}
        </h1>
      {/if}
      <dl class="mt-1 flex flex-wrap gap-x-6 gap-y-1.5 text-sm">
        {#if recorded}<div class="flex gap-1.5"><dt class="text-ink-muted">Recorded</dt><dd>{recorded}</dd></div>{/if}
        {#if result}<div class="flex gap-1.5"><dt class="text-ink-muted">Length</dt><dd class="tabular-nums">{fmtDur(result.duration)}</dd></div>{/if}
        {#if result?.language}<div class="flex gap-1.5"><dt class="text-ink-muted">Language</dt><dd>{result.language.toUpperCase()}</dd></div>{/if}
        {#if model}<div class="flex gap-1.5"><dt class="text-ink-muted">Model</dt><dd>Whisper {model}</dd></div>{/if}
      </dl>
    </div>

    {#if transcriptState.recordingId}
      <div class="relative flex flex-wrap gap-2">
        <button type="button" onclick={toggleHub} aria-expanded={aiHubState.open} aria-controls="ask-drawer" class="h-11 rounded-xl border px-4 text-[15px] transition {aiHubState.open ? 'border-brand bg-brand-muted text-brand-hover' : 'border-border-strong bg-surface hover:bg-surface-alt'}">
          Ask about this
        </button>
        <button type="button" onclick={() => toggle("export")} aria-expanded={open === "export"} class="h-11 rounded-xl border border-border-strong bg-surface px-4 text-[15px] transition hover:bg-surface-alt">Export</button>
        <button type="button" onclick={() => toggle("more")} aria-expanded={open === "more"} aria-label="More actions" class="h-11 w-11 rounded-xl border border-border-strong bg-surface text-[15px] transition hover:bg-surface-alt">
          <svg class="mx-auto h-5 w-5" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><circle cx="5" cy="12" r="1.6" /><circle cx="12" cy="12" r="1.6" /><circle cx="19" cy="12" r="1.6" /></svg>
        </button>

        {#if open === "export"}
          <div transition:pop class="absolute top-full right-0 z-50 mt-2 w-64 rounded-xl border border-border bg-surface py-2 shadow-xl">
            {#each EXPORT_FORMATS as f (f.fmt)}
              <button type="button" onclick={() => onExport(f.fmt)} class="block w-full px-4 py-2 text-left text-[15px] hover:bg-surface-alt">{f.label}</button>
            {/each}
            <label class="mt-1 flex items-center gap-2 border-t border-border px-4 pt-3 pb-1 text-sm text-ink-muted" title="Write speaker names as [[wikilinks]] for Obsidian. Markdown only.">
              <input type="checkbox" bind:checked={wikilinks} class="h-4 w-4 accent-brand" />
              Speaker names as Obsidian links
            </label>
          </div>
        {/if}

        {#if open === "more"}
          <div transition:pop class="absolute top-full right-0 z-50 mt-2 w-72 rounded-xl border border-border bg-surface p-4 shadow-xl">
            <label for="transcript-folder-select" class="mb-1.5 block text-sm text-ink-muted">Folder</label>
            <select id="transcript-folder-select" value={rec?.folder_id || ""} onchange={onFolderChange} class="h-10 w-full rounded-lg border border-border-strong bg-surface px-2.5 text-[15px]">
              <option value="">No folder</option>
              {#each visibleFolders() as f (f.id)}<option value={f.id}>{f.name}</option>{/each}
            </select>
            <button
              type="button"
              onclick={() => {
                open = null;
                openTranslate();
              }}
              class="mt-4 h-10 w-full rounded-lg border border-border-strong bg-surface text-[15px] transition hover:bg-surface-alt"
            >
              Translate…
            </button>
            {#if hasTranslations}
              <button
                type="button"
                onclick={() => {
                  open = null;
                  clearTranslations();
                }}
                class="mt-2 h-10 w-full rounded-lg text-[15px] text-ink-muted transition hover:bg-surface-alt hover:text-ink"
              >
                Remove translations from the lines
              </button>
            {/if}
          </div>
        {/if}
      </div>
    {/if}
  </div>

  {#if transcriptState.recordingId}
    <div class="relative flex flex-wrap items-center gap-1.5">
      {#each rec?.tags || [] as tag (tag.id)}
        <span class="group inline-flex h-8 items-center gap-1 rounded-lg bg-selected pr-1 pl-2.5 text-sm">
          #{tag.name}
          <button type="button" onclick={() => onTagToggle(tag.id, false)} aria-label="Remove tag {tag.name}" class="flex h-6 w-6 items-center justify-center rounded text-ink-muted transition hover:bg-border hover:text-ink">
            <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" aria-hidden="true"><path d="M6 6l12 12M18 6L6 18" /></svg>
          </button>
        </span>
      {/each}
      <button type="button" onclick={() => toggle("tags")} aria-expanded={open === "tags"} class="inline-flex h-8 items-center gap-1 rounded-lg border border-dashed border-border-strong px-2.5 text-sm text-ink-muted transition hover:border-ink-muted hover:text-ink">
        <svg class="h-3 w-3" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" aria-hidden="true"><path d="M12 5v14M5 12h14" /></svg>
        Add tag
      </button>
      {#if open === "tags"}
        <div transition:pop class="absolute top-full left-0 z-50 mt-2 w-72 rounded-xl border border-border bg-surface py-2 shadow-xl">
          <form onsubmit={onCreateTag} class="px-3 pb-2">
            <label class="sr-only" for="new-tag-input">Tag name</label>
            <!-- svelte-ignore a11y_autofocus -->
            <input id="new-tag-input" bind:value={newTag} autofocus placeholder="Type a tag and press Enter" class="h-10 w-full rounded-lg border border-border-strong px-3 text-[15px] outline-none focus:border-brand" />
          </form>
          <div class="max-h-60 overflow-y-auto">
            {#each tagsState.tags.filter((t) => !newTag || t.name.toLowerCase().includes(newTag.toLowerCase())) as tag (tag.id)}
              <label class="flex cursor-pointer items-center gap-2.5 px-4 py-2 text-[15px] hover:bg-surface-alt">
                <input type="checkbox" checked={assigned.has(tag.id)} onchange={(e) => onTagToggle(tag.id, (e.target as HTMLInputElement).checked)} class="h-4 w-4 accent-brand" />
                #{tag.name}
              </label>
            {/each}
          </div>
          {#if transcriptState.recordingId}
            <div class="mt-1 border-t border-border px-3 pt-2">
              <button type="button" onclick={onSuggestTags} disabled={suggesting} class="flex h-9 w-full items-center gap-2 rounded-lg px-2 text-left text-[15px] text-brand hover:bg-surface-alt disabled:cursor-wait disabled:opacity-60">
                <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3l1.9 4.6L18.5 9.5l-4.6 1.9L12 16l-1.9-4.6L5.5 9.5l4.6-1.9z" /></svg>
                {suggesting ? "Reading the transcript…" : "Suggest tags with AI"}
              </button>
              {#if suggestions?.length}
                <div class="flex flex-wrap gap-1.5 px-1 pt-2 pb-1">
                  {#each suggestions as s (s.name)}
                    <button type="button" onclick={() => applySuggestion(s)} title={s.tag_id ? `Add the existing tag "${s.name}"` : `Create "${s.name}" and add it`} class="h-8 rounded-lg border border-dashed border-border-strong px-2.5 text-sm text-ink-muted hover:border-brand hover:text-brand">+ {s.name}</button>
                  {/each}
                </div>
              {/if}
              {#if suggestError}<p class="px-1 pt-1 text-sm text-ink-muted">{suggestError}</p>{/if}
            </div>
          {/if}
        </div>
      {/if}
    </div>
  {/if}
</header>

{#if open}
  <div role="presentation" class="fixed inset-0 z-40" onclick={() => (open = null)}></div>
{/if}
