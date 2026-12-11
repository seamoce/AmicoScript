<script lang="ts">
  export interface Crumb {
    label: string;
    onclick?: () => void;
  }

  let { items }: { items: Crumb[] } = $props();
</script>

<!-- Where this page sits; the last crumb is the page itself. -->
<nav aria-label="Breadcrumb" class="min-w-0">
  <ol class="flex min-w-0 flex-wrap items-center gap-x-1.5 gap-y-1 text-sm">
    {#each items as item, i (i)}
      {@const last = i === items.length - 1}
      <li class="flex min-w-0 items-center gap-1.5">
        {#if last || !item.onclick}
          <span aria-current={last ? "page" : undefined} class="truncate {last ? 'font-medium text-ink' : 'text-ink-muted'}">{item.label}</span>
        {:else}
          <button type="button" onclick={item.onclick} class="truncate text-ink-muted underline-offset-2 transition hover:text-brand hover:underline">{item.label}</button>
        {/if}
        {#if !last}
          <svg class="h-3.5 w-3.5 shrink-0 text-border-strong" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 5l7 7-7 7" /></svg>
        {/if}
      </li>
    {/each}
  </ol>
</nav>
