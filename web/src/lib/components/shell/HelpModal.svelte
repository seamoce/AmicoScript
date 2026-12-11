<script lang="ts">
  import { modalState, closeHelpModal, tuiCommand, copyTuiCommand } from "$lib/modals.svelte";
  import ModalScrim from "./ModalScrim.svelte";
  import { versionState } from "$lib/version.svelte";
  import { llmSettings, saveLlmSettings } from "$lib/llm.svelte";

  let copied = $state(false);
  let dockerNote = $state("");

  const repo = $derived(versionState.githubUrl.split("/releases/")[0]);

  /** Inside Docker, "localhost" is the container itself: reach the host's LLM server instead. */
  async function useDockerHost(): Promise<void> {
    let url: URL;
    try {
      url = new URL(llmSettings.baseUrl.trim() || "http://localhost:11434");
    } catch {
      url = new URL("http://localhost:11434");
    }
    url.hostname = "host.docker.internal";
    llmSettings.baseUrl = url.toString().replace(/\/$/, "");
    await saveLlmSettings();
    dockerNote = `AI base URL set to ${llmSettings.baseUrl}`;
  }

  async function copy() {
    copied = await copyTuiCommand();
    if (copied) setTimeout(() => (copied = false), 1500);
  }
</script>

<ModalScrim open={modalState.helpVisible} onClose={closeHelpModal}>
  <div role="presentation" class="w-full max-w-lg rounded-2xl bg-surface p-6 shadow-xl" onclick={(e) => e.stopPropagation()}>
    <div class="mb-3 flex items-center justify-between">
      <h2 class="text-sm font-semibold text-ink">Help &amp; terminal UI</h2>
      <button onclick={closeHelpModal} class="text-ink-muted hover:text-ink" aria-label="Close">
        <svg class="h-4 w-4" fill="none" stroke="currentColor" stroke-width="2" viewBox="0 0 24 24">
          <path stroke-linecap="round" stroke-linejoin="round" d="M6 18L18 6M6 6l12 12" />
        </svg>
      </button>
    </div>
    <p class="mb-2 text-sm text-ink-muted">AmicoScript also ships a terminal UI that talks to this same backend:</p>
    <div class="flex items-center gap-2 rounded-lg border border-border bg-surface-alt px-3 py-2">
      <code class="flex-1 overflow-x-auto whitespace-nowrap text-xs text-ink">{tuiCommand()}</code>
      <button
        onclick={copy}
        class="shrink-0 rounded-md border border-border px-2 py-1 text-xs text-ink-muted transition hover:border-brand hover:text-brand"
      >
        {copied ? "Copied!" : "Copy"}
      </button>
    </div>

    <h3 class="mt-5 mb-1 text-sm font-semibold text-ink">Running in Docker?</h3>
    <p class="mb-2 text-sm text-ink-muted">An AI server on your computer is at <code class="rounded bg-surface-alt px-1">host.docker.internal</code>, not <code class="rounded bg-surface-alt px-1">localhost</code>.</p>
    <button type="button" onclick={useDockerHost} class="rounded-md bg-brand px-3 py-1.5 text-xs text-white hover:bg-brand-hover">Use host.docker.internal</button>
    {#if dockerNote}<p class="mt-2 text-xs text-good">{dockerNote}</p>{/if}

    <h3 class="mt-5 mb-1 text-sm font-semibold text-ink">More help</h3>
    <ul class="flex flex-col gap-1 text-sm">
      <li><a href="{repo}#readme" target="_blank" rel="noopener" class="text-brand hover:underline">README: setup and usage guide ↗</a></li>
      <li><a href="{repo}/blob/main/CHANGELOG.md" target="_blank" rel="noopener" class="text-brand hover:underline">Changelog: version history ↗</a></li>
      <li><a href="{repo}/issues/new/choose" target="_blank" rel="noopener" class="text-brand hover:underline">Report a problem on GitHub ↗</a></li>
    </ul>
  </div>
</ModalScrim>
