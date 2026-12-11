<script lang="ts">
  import {
    llmCatalog,
    llmSettings,
    modelsBrowser,
    getProvider,
    providerNotes,
    applyProvider,
    detectServers,
    useServer,
    saveLlmSettings,
    openModelsBrowser,
    refreshModelsBrowser,
    selectLlmModel,
    pullLlmModel,
    testLlmConnection,
    popularModels,
    embeddingModels,
    type DetectedServer,
  } from "$lib/llm.svelte";

  let detecting = $state(false);
  let detectStatus = $state("");
  let detectTone = $state<"info" | "ok" | "error">("info");
  let detectResults = $state<DetectedServer[]>([]);
  let showApiKey = $state(false);
  let saveTimer: ReturnType<typeof setTimeout> | undefined;

  const provider = $derived(getProvider(llmSettings.provider));
  const apiKeyRequirement = $derived(
    provider?.api_key === "required"
      ? `(required${provider.key_hint ? ` — ${provider.key_hint}` : ""})`
      : provider?.api_key === "none"
        ? "(not needed)"
        : "(optional)",
  );

  function gb(bytes: number): string {
    return bytes >= 1e9 ? `${(bytes / 1e9).toFixed(1)} GB` : `${Math.round(bytes / 1e6)} MB`;
  }

  function pullPercent(id: string): string {
    const p = modelsBrowser.progress[id];
    return p?.total ? `${Math.floor((p.completed / p.total) * 100)}%` : "…";
  }

  /** "downloading · 1.2 GB of 3.4 GB" — Ollama's own status word, then bytes when it reports them. */
  function pullLine(id: string): string {
    const p = modelsBrowser.progress[id];
    if (!p) return "";
    const status = p.status.startsWith("pulling ") && p.total ? "Downloading" : p.status.charAt(0).toUpperCase() + p.status.slice(1);
    return p.total ? `${status} · ${gb(p.completed)} of ${gb(p.total)}` : status;
  }

  const activePulls = $derived(Object.keys(modelsBrowser.progress).filter((id) => modelsBrowser.pulling[id] === "pulling"));

  function debouncedSave() {
    clearTimeout(saveTimer);
    saveTimer = setTimeout(saveLlmSettings, 600);
  }

  function onProviderChange(e: Event) {
    applyProvider((e.target as HTMLSelectElement).value, { fillUrl: true });
    debouncedSave();
  }

  async function onDetect() {
    detecting = true;
    detectStatus = "Checking the usual ports…";
    detectTone = "info";
    detectResults = [];
    const result = await detectServers();
    detectResults = result.servers;
    detectStatus = result.status;
    detectTone = result.tone;
    detecting = false;
  }

  function onUseServer(server: DetectedServer) {
    useServer(server);
    detectStatus = server.needs_api_key ? `Selected ${server.label}. Paste its API key below, then save.` : `Selected ${server.label}.`;
    detectTone = "ok";
  }

  async function onBrowseModels() {
    if (modelsBrowser.open) modelsBrowser.open = false;
    else await openModelsBrowser();
  }
</script>

<div class="flex flex-col gap-3 text-sm">
  <div>
    <label for="llm-provider-select" class="mb-1 block font-medium text-ink">Provider</label>
    <select
      id="llm-provider-select"
      value={llmSettings.provider}
      onchange={onProviderChange}
      class="w-full rounded-lg border border-border bg-surface px-2.5 py-1.5 text-sm focus:outline-none focus:ring-1 focus:ring-brand"
    >
      {#each llmCatalog.providers as p}
        <option value={p.id}>{p.label}</option>
      {/each}
    </select>
    {#if provider}
      <p id="llm-provider-notes" class="mt-1 text-ink-muted">{providerNotes(provider)}</p>
      {#if provider.docs_url}
        <a id="llm-provider-docs" href={provider.docs_url} target="_blank" rel="noopener" class="text-brand hover:underline">Docs ↗</a>
      {/if}
    {/if}
  </div>

  <div>
    <button
      id="llm-detect-btn"
      onclick={onDetect}
      disabled={detecting}
      class="w-full rounded-lg border border-border px-2.5 py-1.5 text-sm text-ink-muted transition hover:border-brand hover:text-brand"
    >
      {detecting ? "Scanning…" : "Auto-detect a running server"}
    </button>
    {#if detectStatus}
      <p id="llm-detect-status" class="mt-1 {detectTone === 'error' ? 'text-danger' : detectTone === 'ok' ? 'text-good' : 'text-ink-muted'}">
        {detectStatus}
      </p>
    {/if}
    {#if detectResults.length}
      <div id="llm-detect-results" class="mt-1 flex flex-col gap-1.5">
        {#each detectResults as server}
          <div class="flex items-center justify-between gap-2 rounded-lg border border-border p-1.5">
            <div class="min-w-0">
              <p class="truncate text-sm font-semibold text-ink">{server.label}</p>
              <p class="truncate text-[13px] text-ink-muted">
                {server.base_url} · {server.needs_api_key ? "needs an API key" : `${server.model_count || 0} model(s)`}
              </p>
            </div>
            <button onclick={() => onUseServer(server)} class="shrink-0 rounded-md bg-brand px-2 py-1 text-[13px] text-white transition hover:bg-brand-hover">
              Use
            </button>
          </div>
        {/each}
      </div>
    {/if}
  </div>

  <div>
    <label for="llm-base-url" class="mb-1 block text-ink-muted">Base URL</label>
    <input
      id="llm-base-url"
      type="text"
      placeholder={provider?.base_url || "https://your-server.example.com"}
      bind:value={llmSettings.baseUrl}
      oninput={debouncedSave}
      class="w-full rounded-lg border border-border px-2.5 py-1.5 text-sm focus:outline-none focus:ring-1 focus:ring-brand"
    />
    {#if llmSettings.urlNote}
      <p id="llm-url-note" class="mt-1 text-ink-muted">{llmSettings.urlNote}</p>
    {/if}
  </div>

  <div class="relative">
    <label for="llm-model-input" class="mb-1 block text-ink-muted">Model</label>
    <div class="flex gap-1">
      <input
        id="llm-model-input"
        type="text"
        bind:value={llmSettings.modelName}
        oninput={debouncedSave}
        class="flex-1 rounded-lg border border-border px-2.5 py-1.5 text-sm focus:outline-none focus:ring-1 focus:ring-brand"
      />
      <button
        id="llm-browse-models-btn"
        onclick={onBrowseModels}
        title={provider?.supports_pull ? "Browse and download models" : "Browse the models this server has loaded"}
        class="shrink-0 rounded-lg border border-border px-2 py-1.5 text-ink-muted transition hover:border-brand hover:text-brand"
      >
        Browse
      </button>
    </div>

    {#each activePulls as id (id)}
      <p class="mt-1 text-[13px] text-ink-muted" aria-live="polite">{id}: {pullLine(id)}{modelsBrowser.progress[id]?.total ? ` (${pullPercent(id)})` : ""}</p>
    {/each}

    {#if modelsBrowser.open}
      <div id="llm-models-panel" class="absolute z-10 mt-1 w-full rounded-lg border border-border bg-surface shadow-lg">
        <div class="flex items-center justify-between border-b border-border px-3 py-1.5">
          <span class="font-medium text-ink-muted">Models</span>
          <button id="llm-refresh-models-btn" onclick={() => refreshModelsBrowser()} class="text-ink-muted hover:text-brand">↻ Refresh</button>
        </div>
        {#if modelsBrowser.installed.length}
          <div id="llm-installed-section">
            <div id="llm-installed-list">
              {#each modelsBrowser.installed as m}
                <div class="flex items-center px-3 py-1.5 text-sm hover:bg-surface-alt">
                  <button onclick={() => selectLlmModel(m.id)} class="flex-1 truncate text-left font-medium text-ink transition hover:text-brand">
                    {m.id}
                  </button>
                  <span class="shrink-0 text-ink-muted">installed</span>
                </div>
              {/each}
            </div>
          </div>
        {/if}
        {#if provider?.supports_pull}
          {#snippet catalogRow(m: { id: string; label: string; size: string; note: string }, onPick: () => void, use: "chat" | "embedding")}
            {@const p = modelsBrowser.progress[m.id]}
            {@const installed = modelsBrowser.installed.some((i) => i.id === m.id || i.id === `${m.id}:latest`)}
            <div class="px-3 py-1.5 text-sm hover:bg-surface-alt">
              <div class="flex items-center justify-between gap-2">
                <button onclick={onPick} class="min-w-0 flex-1 text-left transition hover:text-brand" title="Use {m.id}">
                  <span class="block truncate text-ink">{m.label} <span class="text-ink-muted">· {m.size}</span></span>
                  <span class="block truncate text-[12px] text-ink-muted">{m.note}</span>
                </button>
                {#if installed && !modelsBrowser.pulling[m.id]}
                  <span class="shrink-0 text-[13px] text-ink-muted">Installed</span>
                {:else}
                <button
                  onclick={() => pullLlmModel(m.id, use)}
                  disabled={modelsBrowser.pulling[m.id] === "pulling"}
                  title="Download {m.id}"
                  class="shrink-0 rounded border border-border px-2 py-0.5 text-[13px] tabular-nums text-ink-muted transition hover:border-brand hover:text-brand disabled:cursor-wait"
                >
                  {modelsBrowser.pulling[m.id] === "pulling" ? pullPercent(m.id) : modelsBrowser.pulling[m.id] === "ok" ? "✓" : modelsBrowser.pulling[m.id] === "error" ? "Retry" : "Pull"}
                </button>
                {/if}
              </div>
              {#if p && !p.error}
                <div class="mt-1.5 h-1.5 overflow-hidden rounded-full bg-surface-alt" role="progressbar" aria-label="Downloading {m.id}" aria-valuemin="0" aria-valuemax="100" aria-valuenow={p.total ? Math.round((p.completed / p.total) * 100) : undefined}>
                  <div class="h-full rounded-full bg-brand transition-[width] duration-300 {p.total ? '' : 'w-1/3 animate-pulse'}" style={p.total ? `width: ${(p.completed / p.total) * 100}%` : ""}></div>
                </div>
                <p class="mt-1 text-[12px] text-ink-muted">{pullLine(m.id)}</p>
              {:else if p?.error}
                <p class="mt-1 text-[12px] text-danger">{p.error}</p>
              {/if}
            </div>
          {/snippet}
          <div id="llm-popular-list" class="max-h-80 overflow-y-auto">
            <p class="px-3 pt-2 pb-1 text-[12px] font-medium tracking-wide text-ink-muted uppercase">For summaries and questions</p>
            {#each popularModels() as m (m.id)}
              {@render catalogRow(m, () => selectLlmModel(m.id), "chat")}
            {/each}
            <p class="border-t border-border px-3 pt-2 pb-1 text-[12px] font-medium tracking-wide text-ink-muted uppercase">For asking your library</p>
            {#each embeddingModels() as m (m.id)}
              {@render catalogRow(m, () => {
                llmSettings.embeddingModel = m.id;
                modelsBrowser.open = false;
                saveLlmSettings();
              }, "embedding")}
            {/each}
          </div>
        {/if}
      </div>
    {/if}
  </div>

  <div>
    <label for="llm-api-key" class="mb-1 block text-ink-muted">API key {apiKeyRequirement}</label>
    <div class="relative">
      <input
        id="llm-api-key"
        type={showApiKey ? "text" : "password"}
        autocomplete="off"
        bind:value={llmSettings.apiKey}
        placeholder={llmSettings.apiKeyMasked ? "Saved. Type a new key to replace it" : ""}
        oninput={() => {
          llmSettings.apiKeyMasked = !llmSettings.apiKey && llmSettings.apiKeySaved;
          if (llmSettings.apiKey) llmSettings.apiKeySaved = true;
          debouncedSave();
        }}
        class="w-full rounded-lg border border-border px-2.5 py-1.5 pr-9 text-sm focus:outline-none focus:ring-1 focus:ring-brand"
      />
      {#if llmSettings.apiKey}
        <button
          id="llm-key-eye"
          type="button"
          onclick={() => (showApiKey = !showApiKey)}
          aria-label={showApiKey ? "Hide the key" : "Show the key"}
          class="absolute inset-y-0 right-0 flex items-center px-2.5 text-ink-muted hover:text-ink"
        >
          {#if showApiKey}
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 3l18 18M10.6 10.6a2 2 0 0 0 2.8 2.8M9.9 4.2A10 10 0 0 1 12 4c5 0 9 4.5 10 8a12 12 0 0 1-3 4.3M6.1 6.1A12 12 0 0 0 2 12c1 3.5 5 8 10 8a10 10 0 0 0 4.2-.9" /></svg>
          {:else}
            <svg class="h-4 w-4" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M2 12c1-3.5 5-8 10-8s9 4.5 10 8c-1 3.5-5 8-10 8S3 15.5 2 12z" /><circle cx="12" cy="12" r="3" /></svg>
          {/if}
        </button>
      {/if}
    </div>
    {#if llmSettings.apiKeyMasked}
      <p class="mt-1 text-[13px] text-ink-muted">
        A key is saved. For safety it is never shown again.
        <button type="button" class="text-danger hover:underline" onclick={() => { llmSettings.apiKeyMasked = false; llmSettings.apiKeySaved = false; llmSettings.apiKey = ""; saveLlmSettings(); }}>Remove it</button>
      </p>
    {/if}
  </div>

  {#if provider?.cloud}
    <label id="llm-cloud-consent" class="flex items-center gap-2 text-ink-muted">
      <input
        id="llm-allow-cloud"
        type="checkbox"
        bind:checked={llmSettings.allowCloud}
        onchange={debouncedSave}
        class="rounded border-border text-brand focus:ring-brand"
      />
      I consent to sending transcript data to this cloud provider.
    </label>
  {/if}

  <div>
    <label for="llm-context-tokens" class="mb-1 block text-ink-muted">Context budget (tokens)</label>
    <input
      id="llm-context-tokens"
      type="number"
      bind:value={llmSettings.contextTokens}
      oninput={debouncedSave}
      class="w-full rounded-lg border border-border px-2.5 py-1.5 text-sm focus:outline-none focus:ring-1 focus:ring-brand"
    />
  </div>

  <div>
    <label for="llm-embedding-model" class="mb-1 block text-ink-muted">Embedding model for library questions (optional)</label>
    <input
      id="llm-embedding-model"
      type="text"
      placeholder="e.g. nomic-embed-text"
      bind:value={llmSettings.embeddingModel}
      oninput={debouncedSave}
      class="w-full rounded-lg border border-border px-2.5 py-1.5 text-sm focus:outline-none focus:ring-1 focus:ring-brand"
    />
    <p class="mt-1 text-[13px] text-ink-muted">Finds passages by meaning when you ask your whole library. Without one, AmicoScript matches keywords.</p>
  </div>

  <div class="flex items-center justify-between gap-2">
    <button
      id="llm-test-btn"
      onclick={testLlmConnection}
      class="flex-1 rounded-lg border border-border px-2.5 py-1.5 text-ink-muted transition hover:border-brand hover:text-brand"
    >
      Test Connection
    </button>
  </div>
  {#if llmSettings.testStatus}
    <p id="llm-test-status" class="{llmSettings.testTone === 'ok' ? 'text-good' : llmSettings.testTone === 'error' ? 'text-danger' : 'text-ink-muted'}">
      {llmSettings.testStatus}
    </p>
  {/if}
</div>
