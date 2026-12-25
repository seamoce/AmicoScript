import AmicoCore
import SwiftUI

/// What the reader shows: the whole transcript, or only its bookmarks and notes.
enum ReaderFilter: Hashable { case all, marked }

/// The name of the filtered view lives in this one key, so renaming it is a one-line change.
var momentsTitle: String { ui("Bookmarks and notes") }

func untitledBookmark(_ at: Double) -> String { ui("Bookmark at %@", clockText(at)) }

/// Capsule chips: All, Bookmarks and notes ‹N›, and the voices chip when names are still to confirm.
struct ReaderFilterRow: View {
    @Binding var filter: ReaderFilter
    let count: Int
    let voices: Int?
    let reviewVoices: () -> Void

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) { chips; Spacer(minLength: 0); voicesChip }
            VStack(alignment: .leading, spacing: 4) {
                HStack(spacing: 8) { chips }
                voicesChip
            }
            VStack(alignment: .leading, spacing: 4) { chips; voicesChip }
        }
    }

    @ViewBuilder private var chips: some View {
        chip(ui("All"), .all)
        chip("\(momentsTitle) \(count.formatted())", .marked)
    }

    private func chip(_ title: String, _ value: ReaderFilter) -> some View {
        let selected = filter == value
        return Button { filter = value } label: {
            Text(title).font(PlexType.sans(15, .medium, relativeTo: .subheadline)).lineLimit(1)
                .foregroundStyle(selected ? Palette.surface : Palette.ink)
                .padding(.horizontal, 14).frame(minHeight: 36)
                .background(selected ? Palette.ink : Palette.surface, in: Capsule())
                .overlay { Capsule().strokeBorder(selected ? Palette.ink : Palette.border, lineWidth: 1) }
                .frame(minHeight: Metrics.minimumTarget).contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .accessibilityAddTraits(selected ? [.isSelected] : [])
    }

    @ViewBuilder private var voicesChip: some View {
        if let voices {
            Button(action: reviewVoices) {
                HStack(spacing: 6) {
                    Image(systemName: "person").font(.system(size: 14, weight: .semibold)).accessibilityHidden(true)
                    Text(ui("%lld voices", voices)).lineLimit(1)
                }
                .font(PlexType.sans(14, .bold, relativeTo: .subheadline)).foregroundStyle(Palette.brand)
                .padding(.horizontal, 12).frame(minHeight: 36)
                .background(Palette.brandMuted, in: Capsule())
                .frame(minHeight: Metrics.minimumTarget).contentShape(Rectangle())
            }
            .buttonStyle(NotebookPress())
            .accessibilityLabel(ui("%lld voices, names to confirm", voices))
            .accessibilityHint(ui("Review"))
        }
    }
}

/// One bookmark or note in the filtered list.
struct MomentCard: View {
    let moment: ClipMoment
    let line: TranscriptSegment?
    let speaker: String?

    private var time: Double { line?.start ?? moment.at }

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Image(systemName: moment.bookmarked ? "bookmark.fill" : "pencil")
                    .font(.system(size: 13, weight: .medium))
                    .foregroundStyle(moment.bookmarked ? Palette.brand : Palette.inkMuted)
                Text(ui(moment.bookmarked ? "Bookmark" : "Note")).font(PlexType.sans(13, .bold, relativeTo: .footnote))
                    .foregroundStyle(moment.bookmarked ? Palette.brand : Palette.inkMuted)
                if let speaker {
                    Text(verbatim: "· \(speaker)").font(PlexType.sans(13, relativeTo: .footnote)).foregroundStyle(Palette.inkMuted)
                        .lineLimit(1)
                }
                Spacer(minLength: 8)
                Text(clockText(time)).font(PlexType.mono(13, relativeTo: .footnote)).foregroundStyle(Palette.brand)
            }
            if moment.bookmarked {
                Text(verbatim: moment.name ?? untitledBookmark(time)).font(PlexType.sans(16)).lineSpacing(2)
                if let text = line?.text, !text.isEmpty {
                    Text(verbatim: "“\(text)”").font(PlexType.sans(15, relativeTo: .subheadline)).lineSpacing(2)
                        .padding(.leading, 8)
                        .overlay(alignment: .leading) { Rectangle().fill(Palette.brandMuted).frame(width: 3) }
                }
                if let note = moment.note {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Image(systemName: "pencil").font(.system(size: 13, weight: .medium)).accessibilityHidden(true)
                        Text(verbatim: note).font(PlexType.sans(14, relativeTo: .subheadline)).lineSpacing(2)
                    }.foregroundStyle(Palette.inkMuted)
                }
            } else if let note = moment.note {
                Text(verbatim: note).font(PlexType.sans(16)).lineSpacing(2)
            }
        }
        .foregroundStyle(Palette.ink)
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 14).padding(.vertical, 12)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: Metrics.cardRadius))
        .contentShape(RoundedRectangle(cornerRadius: Metrics.cardRadius))
    }
}

/// The floating export action of the filtered list, over a fade to the panel.
struct MomentExportButton: View {
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                Image(systemName: "square.and.arrow.up").font(.system(size: 17, weight: .semibold)).accessibilityHidden(true)
                Text(ui("Export %@", momentsTitle.localizedLowercase)).multilineTextAlignment(.center)
            }
            .font(PlexType.sans(17, .bold)).foregroundStyle(.white)
            .padding(.horizontal, 24).frame(minHeight: Metrics.buttonHeight)
            .background(Palette.brandFill, in: Capsule())
            .shadow(color: Color(red: 28 / 255, green: 38 / 255, blue: 41 / 255).opacity(0.18), radius: 7, y: 4)
            .contentShape(Capsule())
        }
        .buttonStyle(NotebookPress())
        .frame(maxWidth: .infinity)
        .padding(.top, 44)
        .background {
            LinearGradient(stops: [.init(color: Palette.canvas.opacity(0), location: 0), .init(color: Palette.canvas, location: 0.55)],
                           startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea(edges: .bottom).allowsHitTesting(false)
        }
    }
}

/// Write, edit or delete the note of one moment.
struct MomentNoteEditor: View {
    let model: Workstation
    let moment: ClipMoment
    let caption: String
    @State private var text = ""
    @State private var error: String?
    @FocusState private var editing: Bool
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NotebookDrawer(title: ui(moment.note == nil ? "Write a note" : "Edit note"), subtitle: caption, detent: .height(420)) {
            TextField(ui("Note"), text: $text, prompt: Text(verbatim: ""), axis: .vertical)
                .lineLimit(4...10).font(PlexType.sans(17)).focused($editing)
                .padding(.horizontal, 14).padding(.vertical, 12)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 13))
                .overlay {
                    RoundedRectangle(cornerRadius: 13).strokeBorder(editing ? Palette.brand : Palette.border, lineWidth: editing ? 2 : 1)
                        .allowsHitTesting(false)
                }
            if let error { Text(error).font(PlexType.sans(15)).foregroundStyle(Palette.danger) }
            NotebookButton(ui("Save")) { save(text) }
                .disabled(model.busy || text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            if moment.note != nil {
                Button(role: .destructive) { save(nil) } label: {
                    Text(ui("Delete note")).font(PlexType.sans(17, .bold)).foregroundStyle(Palette.danger)
                        .frame(maxWidth: .infinity, minHeight: Metrics.buttonHeight).contentShape(Capsule())
                }.buttonStyle(NotebookPress()).disabled(model.busy)
            }
        }
        .onAppear { text = moment.note ?? "" }
        .task {
            // Wait for the sheet to settle before raising the keyboard.
            try? await Task.sleep(for: .milliseconds(450))
            editing = true
        }
    }

    private func save(_ note: String?) {
        var updated = moment
        updated.note = note
        do { try model.saveMoment(updated); dismiss() }
        catch { self.error = error.localizedDescription }
    }
}

/// Name a bookmark. An empty name leaves it untitled.
struct BookmarkNameEditor: View {
    let model: Workstation
    let moment: ClipMoment
    let caption: String
    @State private var name = ""
    @State private var error: String?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NotebookDrawer(title: ui("Rename bookmark"), subtitle: caption, detent: .height(320)) {
            NotebookDrawerField(title: ui("Name"), text: $name)
            if let error { Text(error).font(PlexType.sans(15)).foregroundStyle(Palette.danger) }
            NotebookButton(ui("Save")) {
                var updated = moment
                updated.name = name
                do { try model.saveMoment(updated); dismiss() }
                catch { self.error = error.localizedDescription }
            }.disabled(model.busy)
        }
        .onAppear { name = moment.name ?? "" }
    }
}
