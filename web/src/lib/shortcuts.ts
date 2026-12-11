import { toggleShortcutsOverlay } from "./modals.svelte";
import { session, toggleDrawer } from "./session.svelte";
import { transcriptState } from "./transcript.svelte";
import { hasPlayer, seekBy, togglePlayPause } from "./waveform.svelte";

let installed = false;

const TEXT_INPUT_TYPES = new Set(["text", "search", "url", "email", "password", "number", "tel", ""]);

/** True while the user is typing somewhere: keys belong to that field. */
function isTyping(el: Element | null): boolean {
  if (!el) return false;
  if (el instanceof HTMLTextAreaElement || el instanceof HTMLSelectElement) return true;
  if (el instanceof HTMLInputElement) return TEXT_INPUT_TYPES.has(el.type);
  return (el as HTMLElement).isContentEditable;
}

/**
 * A button or checkbox keeps focus after it is clicked, and Space would press
 * it again. Only when it was reached with the keyboard should Space go to it;
 * a mouse-focused control gives Space to the player instead.
 */
function spaceBelongsToControl(el: Element | null): boolean {
  if (!el || !(el instanceof HTMLElement)) return false;
  const isControl = el.tagName === "BUTTON" || el.tagName === "A" || el.tagName === "SUMMARY" ||
    (el instanceof HTMLInputElement && (el.type === "checkbox" || el.type === "radio")) ||
    el.getAttribute("role") === "button";
  return isControl && el.matches(":focus-visible");
}

export function initShortcuts(): void {
  if (installed) return;
  installed = true;

  window.addEventListener("keydown", (e) => {
    if (e.defaultPrevented || e.ctrlKey || e.metaKey || e.altKey) return;
    const active = document.activeElement;
    if (isTyping(active)) return;

    const onTranscript = session.activeTab === "transcript" && hasPlayer();

    // Some layouts and remote keyboards report Shift+/ as "/" rather than "?".
    const key = e.key === "/" && e.shiftKey ? "?" : e.key;

    switch (key) {
      case " ":
        if (!onTranscript || spaceBelongsToControl(active)) return;
        e.preventDefault();
        togglePlayPause();
        break;
      case "j":
      case "J":
        if (!onTranscript) return;
        seekBy(-5);
        break;
      case "k":
      case "K":
        if (!onTranscript) return;
        seekBy(5);
        break;
      case "e":
      case "E":
        if (!onTranscript || transcriptState.currentSegmentId === null) return;
        e.preventDefault();
        transcriptState.editRequestId = transcriptState.currentSegmentId;
        break;
      case "[":
        toggleDrawer();
        break;
      case "?":
        toggleShortcutsOverlay();
        break;
      case "Escape":
        toggleShortcutsOverlay(false);
        break;
    }
  });
}
