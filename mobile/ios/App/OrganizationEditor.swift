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
    @State private var creatingInMove = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NotebookDrawer(title: title, subtitle: subtitle, detent: compactDetent, close: close) {
            if creatingInMove { folderForm }
            else {
                switch content {
                case let .rename(clip):
                    NotebookDrawerField(title: ui("Title"), text: $text)
                        .submitLabel(.done).onSubmit { rename(clip) }
                    NotebookButton(ui("Save")) { rename(clip) }.disabled(blank)
                case .newFolder:
                    folderForm
                case let .move(ids):
                    folderPicker(ids)
                case let .tags(ids):
                    tagEditor(ids)
                }
            }
            if let error {
                Label(error, systemImage: "exclamationmark.circle").foregroundStyle(Palette.danger).font(PlexType.sans(15))
            }
        }
        .task { if case let .rename(clip) = content { text = clip.displayTitle } }
    }

    private var title: String {
        if creatingInMove { return ui("New folder") }
        switch content {
        case .rename: return ui("Rename")
        case .newFolder: return ui("New folder")
        case .move: return ui("Move to folder")
        case .tags: return ui("Tags")
        }
    }

    private var subtitle: String? {
        guard !creatingInMove, case let .move(ids) = content, ids.count == 1 else { return nil }
        return model.library?.recordings.first { ids.contains($0.id) }?.clip.displayTitle
    }

    private var compactDetent: PresentationDetent {
        switch content {
        case .rename: .height(230)
        case .newFolder: .height(295)
        case .move: .height(min(450, max(295, 175 + CGFloat((model.library?.folders.count ?? 0) + 1) * 52)))
        case .tags: .medium
        }
    }

    private var blank: Bool { text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private var folderForm: some View {
        VStack(spacing: 8) {
            NotebookDrawerField(title: ui("Folder name"), text: $text)
                .submitLabel(.done).onSubmit(createFolder).padding(.bottom, 6)
            NotebookButton(ui("Create folder"), action: createFolder).disabled(blank)
            NotebookButton(ui("Cancel"), tone: .quiet, action: close)
        }
    }

    private func createFolder() {
        guard !blank else { return }
        apply { try model.createFolder(text); close() }
    }

    private func rename(_ clip: Clip) {
        guard !blank else { return }
        apply { try model.rename(clip.id, to: text); dismiss() }
    }

    private func close() {
        if creatingInMove {
            creatingInMove = false
            text = ""
            error = nil
        } else { dismiss() }
    }

    private func folderPicker(_ ids: Set<UUID>) -> some View {
        let clips = model.library?.recordings.filter { ids.contains($0.id) } ?? []
        return VStack(spacing: 14) {
            VStack(spacing: 0) {
                folderRow(ui("No folder"), id: nil, ids: ids, clips: clips)
                ForEach(model.library?.folders ?? []) { folder in
                    NotebookRule()
                    folderRow(folder.name, id: folder.id, ids: ids, clips: clips)
                }
            }.padding(.horizontal, 14).background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
            NotebookButton(ui("New folder"), icon: "plus", tone: .secondary) {
                text = ""
                error = nil
                creatingInMove = true
            }
        }
    }

    private func folderRow(_ title: String, id: UUID?, ids: Set<UUID>, clips: [LibraryRecording]) -> some View {
        let selected = !clips.isEmpty && clips.allSatisfy { $0.folderID == id }
        return Button {
            apply { try model.move(ids, to: id); dismiss() }
        } label: {
            HStack {
                Label {
                    Text(title)
                } icon: {
                    Image(systemName: id == nil ? "tray" : "folder")
                        .foregroundStyle(id == nil ? Palette.inkMuted : Palette.brand)
                }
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
            NotebookDrawerField(title: ui("Add a tag"), text: $text)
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
