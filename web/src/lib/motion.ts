import { cubicOut } from "svelte/easing";
import { fade, fly, scale, type TransitionConfig } from "svelte/transition";

// Svelte transitions run in JS, so the CSS reduced-motion query does not reach
// them: every transition goes through here and drops to zero when asked.
const reduced = typeof window !== "undefined" && window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;

function d(ms: number): number {
  return reduced ? 0 : ms;
}

/** Side panels and the sidebar: slide in from their edge. */
export function slideFrom(node: Element, { side = "right" }: { side?: "left" | "right" } = {}): TransitionConfig {
  return fly(node, { x: side === "right" ? 32 : -32, duration: d(200), easing: cubicOut, opacity: 0 });
}

/** Menus and popovers: a short drop and fade. */
export function pop(node: Element): TransitionConfig {
  return fly(node, { y: -6, duration: d(140), easing: cubicOut, opacity: 0 });
}

/** Dialogs: settle in from slightly smaller. */
export function dialog(node: Element): TransitionConfig {
  return scale(node, { start: 0.96, duration: d(160), easing: cubicOut, opacity: 0 });
}

export function fadeIn(node: Element, { ms = 150 }: { ms?: number } = {}): TransitionConfig {
  return fade(node, { duration: d(ms) });
}
