<script lang="ts">
  import type { Snippet } from "svelte";
  import { dialog, fadeIn } from "$lib/motion";

  let {
    open,
    onClose,
    align = "center",
    class: extraClass = "",
    children,
  }: {
    open: boolean;
    onClose: () => void;
    align?: "center" | "top";
    class?: string;
    children: Snippet;
  } = $props();

  // The dialog sits in a full-width frame so it can animate; a press on the
  // frame around it counts as a press on the backdrop.
  let frame: HTMLDivElement | undefined = $state();

  function onBackdropMousedown(e: MouseEvent) {
    if (e.target === e.currentTarget || e.target === frame) onClose();
  }

  function onWindowKeydown(e: KeyboardEvent) {
    if (e.key === "Escape") {
      e.preventDefault();
      onClose();
    }
  }
</script>

<svelte:window onkeydown={open ? onWindowKeydown : undefined} />

{#if open}
  <div
    role="presentation"
    class="fixed inset-0 z-50 flex justify-center bg-slate-900/50 {align === 'top' ? 'items-start pt-24' : 'items-center'} {extraClass}"
    onmousedown={onBackdropMousedown}
    transition:fadeIn
  >
    <div bind:this={frame} class="flex w-full justify-center" in:dialog>
      {@render children()}
    </div>
  </div>
{/if}
