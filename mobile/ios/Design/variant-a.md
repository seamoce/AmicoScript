# Variant A: Library

Opens on the list. The quickest to understand and the best with many recordings. Fonts: IBM Plex Sans and IBM Plex Mono. Images: [screens/a](screens/a).

## Navigation

```
Recordings, by day
 ├ recording → transcript → find, edit, export, versions
 ├ title → folder or tag → filtered list → transcript
 ├ pull down, or … → search
 ├ … → select → move, tag, delete
 ├ Import → file picker → new transcription → transcribing
 ├ Record → recording → saved → transcribing
 └ … → settings → appearance (System / Light / Dark), models, diagnostics, welcome, about
```

One `NavigationStack`. Live recording is a full-screen cover. After saving, a bottom drawer slides over the stopped recorder. Rename, new folder, move to folder and tag editing use bottom drawers over the library; long content can scroll and the drawer can expand.

## Home: `07-home`

Replaced on 16 December 2026 by the layout chosen with Simone; `07-home` and `15-cartelle` to `20-per-tag` show the earlier one.

- Title 30 with a chevron, then Import and a … menu with Search, Select, Manage folders and tags, and Settings. The title names what the list shows and opens the filter drawer.
- Filter drawer: **Show**, with a close button and grabber. All recordings is a standalone card, folders and No folder share a card, and tags wrap as pills. All choices show counts. The eight most used tags come first, then All tags. One choice at a time. While a filter is on, a chip under the title shows the count and removes it, and search stays inside the filter. Adding a recording clears the filter.
- Search takes no space: pulling the list down reveals the field (46 high, radius 13, `surfaceAlt`), which opens `10-cerca`.
- Once the title scrolls away, a compact bar shows it at 17 with Search, Import and ….
- List: one `surface` card for each day group, under a 15 medium muted heading. Each row has title (17 bold) and duration (15 mono), then one line of transcript (16, muted), then the date, the folder on `surfaceAlt` with its icon, and the tags in `brand` (14, one line). Under Today and Yesterday the date is only the time.
- Bottom bar through `safeAreaInset(edge: .bottom)`: `canvas`, hairline on top, a round 72 pt Record button in the centre. Hidden in search; selection replaces it with its actions.

## Reading, correction and export

These screens take their layout from B’s `25-leggi`, `27-modifica` and `28-esporta` while keeping IBM Plex. A fixed cobalt header holds the title, position, seekable waveform and transport; in compact-height landscape the player sits to the left. The stone transcript drawer keeps the current segment highlighted and follows playback until the user scrolls. Its grabber expands the text area without hiding the waveform. Timestamps sit beside the text, stacking at accessibility sizes.

Correction has a waveform and play control for the selected excerpt above the editable text. Export is a resizable bottom drawer above the reader. Shared action buttons are capsules; cards and text fields keep their existing corners.

## Recording: `23-registra`, `24-pausa`

Waveform across the full width, 170 high, newest level at the edge between the two colours. Timer 68 mono below, then the status in `danger` or `warning`. Discard, an 88 pt round pause button and Done at the bottom.

## Transcribing: `29-in-corso`, `30-interrotta`

A card above the text: `brandMuted` while running, `surface` when paused, with the percentage, position, bar and one sentence. Three grey placeholder lines follow the last text while running. These show that text is coming, not progress.

## Folders and tags

Only this variant has them: `15-cartelle` to `22-selezione`.

- A recording is in **one folder or none**, and has **any number of tags**.
- Folders are one level deep. The desktop allows nesting (`parent_id`) and colours; iOS does not show either.
- Folders and tags are chosen from the title drawer described in Home. New folder under **… → Manage folders and tags** opens `17-nuova-cartella`.
- `18-sposta`: a single choice, applied on tap. New folder opens the name form within the drawer; creating the folder returns to the choices without moving anything yet.
- `21-tag-reg`: current tags with a remove button, a field to add one, and recent tags. Changes apply at once; Done closes.
- `22-selezione`: Move, Tag and Delete on several recordings. Delete asks once, stating how many.
- Tag names are stored without `#`, trimmed, in lower case, with spaces turned into hyphens. Reusing a name that differs only in case picks the existing tag.

Suggested tables: `folder(id, name, createdAt)`, `clip_folder(clipID PRIMARY KEY, folderID)`, `tag(id, name UNIQUE)`, `clip_tag(clipID, tagID)`. Deleting a recording removes its links.

In **Manage folders and tags**, the trash action asks before deleting. Deleting a folder keeps its recordings, which move to No folder. Deleting a tag only removes it from recordings. If the deleted item was the active filter, the library returns to All recordings.
