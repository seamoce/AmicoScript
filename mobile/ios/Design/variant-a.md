# Variant A: Library

Opens on the list. The quickest to understand and the best with many recordings. Fonts: IBM Plex Sans and IBM Plex Mono. Images: [screens/a](screens/a).

## Navigation

```
Recordings  (All | Folders | Tags)
 ├ recording → transcript → find, edit, export, versions
 ├ folder or tag → filtered list → transcript
 ├ search
 ├ select → move, tag, delete
 ├ Import → file picker → new transcription → transcribing
 ├ Record → recording → saved → transcribing
 └ settings → appearance (System / Light / Dark), models, diagnostics, welcome, about
```

One `NavigationStack`. Live recording is a full-screen cover. After saving, a bottom drawer slides over the stopped recorder. Rename, new folder, move to folder and tag editing use bottom drawers over the library; long content can scroll and the drawer can expand.

## Home: `07-home`

- Large title 34, with Select and Settings on the right.
- Search field: 46 high, radius 13, `surfaceAlt`. Tapping it opens `10-cerca`.
- Segmented control: 48 high, 3 pt inset. The selected segment is `surface`, radius 10, with the only shadow in the app.
- List: one `surface` card. Each row has title (17 bold) and duration (15 mono), then one line of transcript (16, muted), then date, folder and tags separated by middle dots (14, muted, one line).
- Bottom bar through `safeAreaInset(edge: .bottom)`: `canvas`, hairline on top, Import on the left (secondary), Record on the right (primary). It stays visible in All, Folders and Tags, and is hidden in search and selection.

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
- `15-cartelle`: All recordings, No folder, then folders by name, each with its count. New folder opens `17-nuova-cartella`.
- `16-cartella`: recordings in the folder, with chips for the tags used in it. One chip active at a time.
- `19-tag`, `20-per-tag`: the same by tag, with chips for folders.
- `18-sposta`: a single choice, applied on tap. New folder opens the name form within the drawer; creating the folder returns to the choices without moving anything yet.
- `21-tag-reg`: current tags with a remove button, a field to add one, and recent tags. Changes apply at once; Done closes.
- `22-selezione`: Move, Tag and Delete on several recordings. Delete asks once, stating how many.
- Tag names are stored without `#`, trimmed, in lower case, with spaces turned into hyphens. Reusing a name that differs only in case picks the existing tag.

Suggested tables: `folder(id, name, createdAt)`, `clip_folder(clipID PRIMARY KEY, folderID)`, `tag(id, name UNIQUE)`, `clip_tag(clipID, tagID)`. Deleting a recording removes its links.

**Not drawn; confirm with Simone:** renaming and deleting folders and tags. Proposed: long press on the row, then Rename or Delete. Deleting a folder keeps its recordings, which move to No folder. Deleting a tag only removes it from recordings.
