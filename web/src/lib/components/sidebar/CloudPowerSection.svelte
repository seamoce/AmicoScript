<script lang="ts">
  import { transcribeOptions, setCloudPower, setColabUrl } from "$lib/transcribeOptions.svelte";
  import Toggle from "$lib/components/Toggle.svelte";
</script>

<div class="flex flex-col gap-3">
  <div class="flex items-center gap-2">
    <Toggle id="cloud-power-toggle" checked={transcribeOptions.cloudPower} onchange={setCloudPower} label="Enable Cloud Power" />
    <span class="text-[15px] text-ink">Use Cloud Power</span>
  </div>

  {#if transcribeOptions.cloudPower}
    <div id="cloud-power-section">
      <label for="colab-url-input" class="mb-1 block text-sm text-ink-muted">ngrok URL from colab_bridge.ipynb</label>
      <input
        id="colab-url-input"
        type="text"
        placeholder="https://xxxx.ngrok-free.app"
        value={transcribeOptions.colabUrl}
        oninput={(e) => setColabUrl((e.target as HTMLInputElement).value)}
        class="w-full rounded-lg border border-border bg-surface px-3 py-2 text-sm focus:outline-none focus:ring-2 focus:ring-brand"
      />
      <p class="mt-1 text-[13px] text-ink-muted">The URL changes every session. Paste it again after restarting the notebook.</p>
    </div>
  {/if}
  <a
    id="colab-notebook-link"
    href="https://colab.research.google.com/github/seamoce/AmicoScript/blob/main/scripts/colab_bridge.ipynb"
    target="_blank"
    rel="noopener noreferrer"
    class="inline-flex items-center gap-1.5 self-start text-sm text-brand hover:underline"
  >
    Open the notebook in Colab
    <svg class="h-3.5 w-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M14 4h6v6M20 4 10 14M18 14v4a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2h4" /></svg>
  </a>
</div>
