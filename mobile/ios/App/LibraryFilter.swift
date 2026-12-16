import AmicoCore
import SwiftUI

enum LibraryFilter: Equatable {
    case folder(UUID?), tag(String)

    func includes(_ recording: LibraryRecording) -> Bool {
        switch self {
        case let .folder(id): recording.folderID == id
        case let .tag(name): recording.tags.contains(name)
        }
    }

    var symbol: String {
        switch self {
        case .folder(nil): "tray"
        case .folder: "folder"
        case .tag: "tag"
        }
    }
}

/// Opened from the library title: every folder and tag, with its number of recordings.
struct LibraryFilterMenu: View {
    let library: LibrarySnapshot?
    let current: LibraryFilter?
    let choose: (LibraryFilter?) -> Void
    let newFolder: () -> Void

    @State private var showsAllTags = false
    @Environment(\.dynamicTypeSize) private var textSize
    private let commonTags = 8

    private var recordings: [LibraryRecording] { library?.recordings ?? [] }
    private var folders: [RecordingFolder] { library?.folders ?? [] }
    private var tags: [(name: String, count: Int)] {
        Dictionary(grouping: recordings.flatMap(\.tags), by: \.self).map { ($0.key, $0.value.count) }
            .sorted { $0.1 == $1.1 ? $0.0 < $1.0 : $0.1 > $1.1 }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                row(ui("All recordings"), symbol: "line.3.horizontal", filter: nil, count: recordings.count)
                NotebookRule()
                heading("Folders")
                ForEach(folders) { folder in
                    row(folder.name, symbol: "folder", filter: .folder(folder.id))
                    NotebookRule()
                }
                if !folders.isEmpty {
                    row(ui("library.noFolder"), symbol: "tray", filter: .folder(nil))
                    NotebookRule()
                }
                Button(action: newFolder) {
                    HStack(spacing: 12) {
                        Image(systemName: "plus").frame(width: 24).accessibilityHidden(true)
                        Text(ui("New folder"))
                    }
                    .font(PlexType.sans(17, .medium)).foregroundStyle(Palette.brand)
                    .padding(.horizontal, 16).frame(maxWidth: .infinity, minHeight: 46, alignment: .leading)
                    .contentShape(Rectangle())
                }
                .buttonStyle(NotebookPress())
                NotebookRule()
                heading("Tags")
                if tags.isEmpty {
                    Text(ui("Press and hold a recording to add a tag.")).font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.horizontal, 16).padding(.bottom, 16)
                } else { tagCloud }
            }
            .padding(.top, 6)
        }
        .scrollBounceBehavior(.basedOnSize)
        .frame(idealWidth: 322, maxWidth: 420)
        .foregroundStyle(Palette.ink)
        .background(Palette.surface)
        .presentationBackground(Palette.surface)
        .presentationCompactAdaptation(.popover)
    }

    private func heading(_ key: String) -> some View {
        Text(ui(key)).font(PlexType.sans(14, .medium, relativeTo: .subheadline)).foregroundStyle(Palette.inkMuted)
            .accessibilityAddTraits(.isHeader)
            .padding(.horizontal, 16).padding(.top, 12).padding(.bottom, 4)
    }

    private func row(_ name: String, symbol: String, filter: LibraryFilter?, count: Int? = nil) -> some View {
        let selected = current == filter
        return Button { choose(filter) } label: {
            HStack(spacing: 12) {
                // Very large text needs the whole width.
                if !textSize.isAccessibilitySize { Image(systemName: symbol).frame(width: 24).accessibilityHidden(true) }
                Text(name).font(PlexType.sans(17, selected ? .bold : .regular)).multilineTextAlignment(.leading)
                Spacer(minLength: 8)
                if selected { Image(systemName: "checkmark").fontWeight(.semibold).accessibilityHidden(true) }
                Text((count ?? recordings.count { filter?.includes($0) ?? true }).formatted())
                    .font(PlexType.mono(15, relativeTo: .subheadline)).foregroundStyle(Palette.inkMuted)
            }
            .padding(.horizontal, 16).padding(.vertical, 6).frame(minHeight: 46)
            .contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .accessibilityAddTraits(selected ? .isSelected : [])
    }

    private var tagCloud: some View {
        WrappingRow(spacing: 8) {
            ForEach(showsAllTags ? tags : Array(tags.prefix(commonTags)), id: \.name) { tag in
                let selected = current == .tag(tag.name)
                Button { choose(.tag(tag.name)) } label: {
                    HStack(spacing: 6) {
                        Text("#\(tag.name)").font(PlexType.sans(16, .medium)).lineLimit(1)
                        Text(tag.count.formatted()).font(PlexType.sans(14, relativeTo: .subheadline))
                    }
                    .foregroundStyle(selected ? .white : Palette.brand)
                    .padding(.horizontal, 14).frame(minHeight: Metrics.minimumTarget)
                    .background(selected ? Palette.brandFill : Palette.brandMuted, in: Capsule())
                }
                .buttonStyle(NotebookPress())
                .accessibilityAddTraits(selected ? .isSelected : [])
            }
            if !showsAllTags && tags.count > commonTags {
                NotebookButton(ui("All tags"), tone: .quiet, fillsWidth: false) { showsAllTags = true }
            }
        }
        .padding(.horizontal, 16).padding(.top, 2).padding(.bottom, 16)
    }
}

/// Lays children out in lines, like words.
private struct WrappingRow: Layout {
    let spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? 290
        return CGSize(width: width, height: frames(in: width, subviews).map(\.maxY).max() ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        for (view, frame) in zip(subviews, frames(in: bounds.width, subviews)) {
            view.place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), proposal: ProposedViewSize(frame.size))
        }
    }

    private func frames(in width: CGFloat, _ subviews: Subviews) -> [CGRect] {
        var origin = CGPoint.zero
        var lineHeight: CGFloat = 0
        return subviews.map { view in
            var size = view.sizeThatFits(.unspecified)
            size.width = min(size.width, width)
            if origin.x > 0, origin.x + size.width > width {
                origin = CGPoint(x: 0, y: origin.y + lineHeight + spacing)
                lineHeight = 0
            }
            defer { origin.x += size.width + spacing; lineHeight = max(lineHeight, size.height) }
            return CGRect(origin: origin, size: size)
        }
    }
}
