import AmicoCore
import SwiftUI

enum OrganizationSheet: Identifiable {
    case rename(Clip), newFolder, move(Set<UUID>), tags(Set<UUID>)

    var id: String {
        switch self {
        case .rename: "rename"
        case .newFolder: "folder"
        case .move: "move"
        case .tags: "tags"
        }
    }
}

struct OrganizationEditor: View {
    let content: OrganizationSheet
    let model: Workstation
    @State private var text = ""
    @State private var error: String?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 16) {
                    Text(title).font(PlexType.sans(24, .bold, relativeTo: .title2)).accessibilityAddTraits(.isHeader)
                    switch content {
                    case let .rename(clip):
                        field(ui("Title"))
                        NotebookButton(ui("Save")) { apply { try model.rename(clip.id, to: text); dismiss() } }.disabled(blank)
                    case .newFolder:
                        field(ui("Folder name"))
                        NotebookButton(ui("Create folder")) { apply { try model.createFolder(text); dismiss() } }.disabled(blank)
                    case let .move(ids):
                        VStack(spacing: 0) {
                            folderRow(ui("No folder"), id: nil, ids: ids)
                            ForEach(model.library?.folders ?? []) { folder in
                                NotebookRule()
                                folderRow(folder.name, id: folder.id, ids: ids)
                            }
                        }.padding(.horizontal, 14).background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
                    case let .tags(ids):
                        tagEditor(ids)
                    }
                    if let error {
                        Label(error, systemImage: "exclamationmark.circle").foregroundStyle(Palette.danger).font(PlexType.sans(15))
                    }
                }
                .notebookColumn().padding(.vertical, 16)
            }
            .notebookPage()
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(ui("Done")) { dismiss() } } }
        }
        .task { if case let .rename(clip) = content { text = clip.displayTitle } }
    }

    private var title: String {
        switch content {
        case .rename: ui("Rename")
        case .newFolder: ui("New folder")
        case .move: ui("Move to folder")
        case .tags: ui("Tags")
        }
    }

    private var blank: Bool { text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private func field(_ label: String) -> some View {
        TextField(label, text: $text).font(PlexType.sans(17))
            .padding(14).frame(minHeight: 52).background(Palette.surface, in: RoundedRectangle(cornerRadius: 13))
    }

    private func folderRow(_ title: String, id: UUID?, ids: Set<UUID>) -> some View {
        let clips = model.library?.recordings.filter { ids.contains($0.id) } ?? []
        let selected = !clips.isEmpty && clips.allSatisfy { $0.folderID == id }
        return Button {
            apply { try model.move(ids, to: id); dismiss() }
        } label: {
            HStack {
                Label(title, systemImage: id == nil ? "tray" : "folder")
                Spacer()
                if selected { Image(systemName: "checkmark").foregroundStyle(Palette.brand).accessibilityHidden(true) }
            }
            .font(PlexType.sans(17, .medium)).frame(minHeight: 52).contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private func tagEditor(_ ids: Set<UUID>) -> some View {
        let recordings = model.library?.recordings ?? []
        let tags = Set(recordings.flatMap(\.tags)).sorted()
        let current = recordings.first { ids.count == 1 && ids.contains($0.id) }
        return VStack(alignment: .leading, spacing: 12) {
            if let current, !current.tags.isEmpty {
                Text(ui("On this recording")).font(PlexType.sans(15, .medium)).foregroundStyle(Palette.inkMuted)
                ForEach(current.tags, id: \.self) { tag in
                    HStack {
                        Text("#\(tag)").font(PlexType.sans(17))
                        Spacer()
                        NotebookIcon(symbol: "xmark.circle", title: ui("Remove tag %@", tag)) {
                            apply { try model.removeTag(tag, from: current.id) }
                        }
                    }.padding(.leading, 14).background(Palette.surface, in: RoundedRectangle(cornerRadius: 12))
                }
            }
            field(ui("Add a tag"))
            NotebookButton(ui("Add a tag")) { apply { try model.addTag(text, to: ids); text = "" } }.disabled(blank)
            if !tags.isEmpty {
                Text(ui("Tags in the library")).font(PlexType.sans(15, .medium)).foregroundStyle(Palette.inkMuted)
                ForEach(tags.filter { !(current?.tags.contains($0) ?? false) }, id: \.self) { tag in
                    NotebookButton("#\(tag)", icon: "plus", tone: .secondary) { apply { try model.addTag(tag, to: ids) } }
                }
            }
        }
    }

    private func apply(_ action: () throws -> Void) {
        do { try action(); error = nil } catch { self.error = error.localizedDescription }
    }
}
