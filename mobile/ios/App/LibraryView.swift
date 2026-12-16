import AmicoCore
import SwiftUI

struct RecordingLibrary: View {
    enum Shelf: String, CaseIterable { case all, folders, tags }
    enum Group: Equatable { case folder(UUID?), tag(String) }

    let model: Workstation
    let open: (LibraryHit) -> Void
    let transcribe: (Clip) -> Void
    let settings: () -> Void
    let importAudio: () -> Void
    let record: () -> Void

    @State private var shelf: Shelf = .all
    @State private var group: Group?
    @State private var tagFilter: String?
    @State private var folderFilter: UUID?
    @State private var searching = false
    @State private var query = ""
    @State private var hits: [LibraryHit] = []
    @State private var fetching = false
    @State private var selecting = false
    @State private var selected: Set<UUID> = []
    @State private var sheet: OrganizationSheet?
    @State private var deleting: Set<UUID> = []
    @State private var width: CGFloat = 0
    @State private var abandonedDraft: RecordingDraft?
    @FocusState private var searchFocus: Bool
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.colorScheme) private var appearance

    private var recordings: [LibraryRecording] { model.library?.recordings ?? [] }
    private var folders: [RecordingFolder] { model.library?.folders ?? [] }
    private var allTags: [String] { Set(recordings.flatMap(\.tags)).sorted() }
    private var running: Bool { model.phase == .transcribing || model.phase == .warmLoad || model.phase == .pausing }

    var body: some View {
        // A List, so rows get the system swipe actions. Each part of the page is a plain row.
        List {
            if selecting { pageRow { selectionHeader } } else { pageRow { masthead } }
            if let error = model.error, !model.busy {
                pageRow {
                    HStack(alignment: .top) {
                        Label(error, systemImage: "exclamationmark.circle").font(PlexType.sans(15)).foregroundStyle(Palette.danger)
                        Spacer(minLength: 0)
                        NotebookIcon(symbol: "xmark", title: ui("Close")) { model.error = nil }
                    }
                }
            }
            if searching {
                pageRow { searchField }
                pageRow { VStack(alignment: .leading, spacing: 14) { searchResults } }
            } else {
                if !selecting { pageRow { searchLink } }
                if !selecting && group == nil { pageRow { shelfControl } }
                if let group { grouped(group) }
                else if selecting || shelf == .all { library }
                else if shelf == .folders { pageRow { folderList } }
                else { pageRow { tagList } }
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .environment(\.defaultMinListRowHeight, 1)
        .contentMargins(.top, 12, for: .scrollContent)
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .scrollDismissesKeyboard(.interactively)
        .toolbar(.hidden, for: .navigationBar)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if !searching { dock }
        }
        .notebookPage()
        .task(id: query) { await search(query) }
        .sheet(item: $sheet) { content in
            OrganizationEditor(content: content, model: model)
        }
        .confirmationDialog(ui("Discard this recording?"), isPresented: Binding(
            get: { abandonedDraft != nil }, set: { if !$0 { abandonedDraft = nil } }
        ), titleVisibility: .visible, presenting: abandonedDraft) { draft in
            Button(ui("Discard recording"), role: .destructive) { model.discardRecording(draft) }
        } message: { _ in Text(ui("The original audio file will be deleted. This cannot be undone.")) }
    }

    /// Matches `notebookColumn()`: a gutter on iPhone, a centred column on wide screens.
    private var margin: CGFloat { max(Metrics.gutter, (width - Metrics.maximumContentWidth) / 2) }

    private func pageRow<Content: View>(@ViewBuilder _ content: () -> Content) -> some View {
        content()
            .labelStyle(PageLabel())
            .imageScale(.medium)
            .frame(maxWidth: .infinity, alignment: .leading)
            .listRowInsets(EdgeInsets(top: 0, leading: margin, bottom: 14, trailing: margin))
            .listRowSeparator(.hidden)
            .listRowBackground(Color.clear)
    }

    /// Attached to the control that asks, so the system anchors the question there.
    private func confirmsDeletion(_ content: some View, when asking: Bool) -> some View {
        content.confirmationDialog(deleteQuestion, isPresented: Binding(
            get: { asking && !deleting.isEmpty }, set: { if !$0 { deleting = [] } }
        ), titleVisibility: .visible, presenting: deleting) { ids in
            Button(ui(ids.count == 1 ? "Delete recording" : "Delete"), role: .destructive) {
                withAnimation { update { try model.delete(ids) } }
                selected.subtract(ids)
                if selected.isEmpty { selecting = false }
            }
        } message: { _ in Text(ui("The audio and its transcripts will disappear from this iPhone. This cannot be undone.")) }
    }

    private var masthead: some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 0))
        return layout {
            if group != nil && !searching {
                NotebookIcon(symbol: "chevron.left", title: ui("Back")) { group = nil; tagFilter = nil; folderFilter = nil }
            }
            Text(groupTitle)
                .font(PlexType.sans(textSize.isAccessibilitySize ? 30 : 34, .bold, relativeTo: .largeTitle))
                .tracking(-0.68)
                .accessibilityAddTraits(.isHeader)
                .frame(maxWidth: .infinity, alignment: .leading)
            if !searching {
                HStack(spacing: 0) {
                    NotebookIcon(symbol: "checklist", title: ui("Select")) { selecting = true }
                        .disabled(recordings.isEmpty || model.busy)
                    NotebookIcon(symbol: "slider.horizontal.3", title: ui("Settings"), action: settings)
                        .disabled(model.busy)
                }
            }
        }
    }

    private var selectionHeader: some View {
        let visible = Set((group.map(entries) ?? recordings).map(\.id))
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
        return layout {
            Button(ui("Cancel")) { selecting = false; selected = [] }
                .frame(minWidth: Metrics.minimumTarget, minHeight: Metrics.minimumTarget)
            Text(ui("%lld selected", Int64(selected.count)))
                .font(PlexType.sans(20, .bold, relativeTo: .title3)).foregroundStyle(Palette.ink)
                .accessibilityAddTraits(.isHeader)
                .frame(maxWidth: .infinity, alignment: textSize.isAccessibilitySize ? .leading : .center)
            Button(ui(visible.isSubset(of: selected) ? "Select none" : "Select all")) {
                selected = visible.isSubset(of: selected) ? [] : visible
            }
            .frame(minWidth: Metrics.minimumTarget, minHeight: Metrics.minimumTarget)
            .disabled(visible.isEmpty)
        }
        .font(PlexType.sans(17, .medium)).foregroundStyle(Palette.brand)
        .buttonStyle(NotebookPress())
    }

    private var groupTitle: String {
        switch group {
        case .folder(let id): folders.first(where: { $0.id == id })?.name ?? ui("library.noFolder")
        case .tag(let name): "#\(name)"
        case nil: ui("Recordings")
        }
    }

    private var searchLink: some View {
        Button { searching = true; searchFocus = true } label: {
            Label(ui("Search transcripts"), systemImage: "magnifyingglass")
                .font(PlexType.sans(17))
                .foregroundStyle(Palette.inkMuted)
                .padding(.horizontal, 15)
                .frame(maxWidth: .infinity, minHeight: 46, alignment: .leading)
                .background(Palette.surfaceAlt, in: RoundedRectangle(cornerRadius: 13))
        }
        .buttonStyle(NotebookPress())
        .disabled(model.busy)
    }

    private var searchField: some View {
        HStack(spacing: 8) {
            HStack(spacing: 10) {
                Image(systemName: "magnifyingglass").foregroundStyle(Palette.inkMuted).accessibilityHidden(true)
                TextField(ui("Search transcripts"), text: $query)
                    .font(PlexType.sans(17)).focused($searchFocus).submitLabel(.search)
            }
            .padding(.horizontal, 15).frame(minHeight: 46)
            .background(Palette.surfaceAlt, in: RoundedRectangle(cornerRadius: 13))
            NotebookIcon(symbol: "xmark", title: ui("Close search")) {
                query = ""; searching = false; searchFocus = false
            }
        }
        .onAppear { searchFocus = true }
    }

    private var shelfControl: some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 4)) : AnyLayout(HStackLayout(spacing: 2))
        return layout {
            ForEach(Shelf.allCases, id: \.self) { item in
                Button { shelf = item; group = nil; tagFilter = nil; folderFilter = nil } label: {
                    Text(ui(item == .all ? "library.tab.all" : item.rawValue.capitalized))
                        .font(PlexType.sans(16, shelf == item ? .bold : .medium))
                        .foregroundStyle(shelf == item ? Palette.ink : Palette.inkMuted)
                        .frame(maxWidth: .infinity, minHeight: 42)
                        .padding(.horizontal, 4)
                        .background {
                            if shelf == item {
                                RoundedRectangle(cornerRadius: 10).fill(Palette.surface)
                                    .shadow(color: .black.opacity(appearance == .dark ? 0 : 0.13), radius: 1, y: 1)
                            }
                        }
                }
                .buttonStyle(NotebookPress())
                .accessibilityAddTraits(shelf == item ? .isSelected : [])
            }
        }
        .padding(3)
        .background(Palette.surfaceAlt, in: RoundedRectangle(cornerRadius: 13))
    }

    @ViewBuilder private var library: some View {
        if !selecting {
            ForEach(model.pendingRecordings) { draft in pageRow { recoveryCard(draft) } }
        }
        if recordings.isEmpty && model.pendingRecordings.isEmpty {
            pageRow {
                NotebookEmpty(symbol: "waveform", title: ui("No recordings yet"),
                              subtitle: ui("Record something now, or import an M4A or WAV file."))
            }
        } else if !recordings.isEmpty {
            let ordered = running ? recordings.filter { $0.id == model.clip?.id } + recordings.filter { $0.id != model.clip?.id } : recordings
            recordingCard(ordered)
        }
    }

    private func recordingCard(_ entries: [LibraryRecording]) -> some View {
        ForEach(entries) { entry in
            let top = entry.id == entries.first?.id ? Metrics.cardRadius : 0
            let bottom = entry.id == entries.last?.id ? Metrics.cardRadius : 0
            confirmsDeletion(recordingRow(entry), when: !selecting && deleting == [entry.id])
                .overlay(alignment: .bottom) { if bottom == 0 { NotebookRule() } }
                .listRowInsets(EdgeInsets(top: 0, leading: margin + 16, bottom: 0, trailing: margin + 16))
                .listRowSeparator(.hidden)
                .listRowBackground(
                    UnevenRoundedRectangle(topLeadingRadius: top, bottomLeadingRadius: bottom,
                                           bottomTrailingRadius: bottom, topTrailingRadius: top)
                        .fill(Palette.surface).padding(.horizontal, margin)
                )
                .swipeActions(edge: .trailing) {
                    if !model.busy && !selecting {
                        // No destructive role: the row must stay in place until the question is answered.
                        Button(ui("Delete"), systemImage: "trash") { deleting = [entry.id] }.tint(Palette.dangerFill)
                        Button(ui("Move"), systemImage: "folder") { sheet = .move([entry.id]) }.tint(Palette.brandFill)
                    }
                }
                .swipeActions(edge: .leading) {
                    if !model.busy && !selecting {
                        Button(ui("Rename"), systemImage: "pencil") { sheet = .rename(entry.clip) }.tint(Palette.neutralFill)
                    }
                }
        }
    }

    private func recordingRow(_ entry: LibraryRecording) -> some View {
        let active = running && entry.clip.id == model.clip?.id
        return Button {
            if selecting {
                if selected.contains(entry.id) { selected.remove(entry.id) } else { selected.insert(entry.id) }
            } else { open(LibraryHit(clip: entry.clip)) }
        } label: {
            HStack(spacing: 10) {
                if selecting {
                    Image(systemName: selected.contains(entry.id) ? "checkmark.circle.fill" : "circle")
                        .foregroundStyle(selected.contains(entry.id) ? Palette.brand : Palette.mark)
                        .accessibilityHidden(true)
                }
                VStack(alignment: .leading, spacing: 4) {
                    let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 8))
                    layout {
                        Text(entry.clip.displayTitle).font(PlexType.sans(17, .bold))
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text(clockText(entry.clip.duration)).font(PlexType.mono(15, relativeTo: .subheadline))
                            .foregroundStyle(Palette.inkMuted)
                    }
                    if active {
                        if model.phase == .warmLoad {
                            Text(ui("Preparing the model")).foregroundStyle(Palette.brand)
                        } else if let job = model.job {
                            NotebookProgress(value: job.completedSeconds / job.duration)
                            Text(ui("%@. Keep the app open.", (job.completedSeconds / job.duration).formatted(.percent.precision(.fractionLength(0)))))
                                .foregroundStyle(Palette.inkMuted)
                        }
                    } else {
                        if let saved = entry.savedSeconds {
                            Text(ui("Saved up to %@", clockText(saved))).foregroundStyle(Palette.warning)
                        } else {
                            Text(entry.excerpt ?? ui("Not transcribed"))
                                .lineLimit(textSize.isAccessibilitySize ? nil : 1).foregroundStyle(Palette.inkMuted)
                        }
                        let metadata = metadata(for: entry)
                        if !metadata.isEmpty {
                            Text(metadata).font(PlexType.sans(14, relativeTo: .subheadline))
                                .lineLimit(textSize.isAccessibilitySize ? nil : 1).foregroundStyle(Palette.inkMuted)
                        }
                    }
                }
                .font(PlexType.sans(16))
                .multilineTextAlignment(.leading)
            }
            .padding(.vertical, 13)
            .frame(minHeight: 52)
            .contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .disabled(model.busy && !active)
        .accessibilityAddTraits(selecting && selected.contains(entry.id) ? .isSelected : [])
        .contextMenu { if !model.busy && !selecting { rowActions(entry) } }
    }

    @ViewBuilder private func rowActions(_ entry: LibraryRecording) -> some View {
        Button(ui("Rename"), systemImage: "pencil") { sheet = .rename(entry.clip) }
        Button(ui("Move to folder"), systemImage: "folder") { sheet = .move([entry.id]) }
        Button(ui("Tags"), systemImage: "tag") { sheet = .tags([entry.id]) }
        Button(ui(entry.excerpt == nil && entry.savedSeconds == nil ? "Transcribe" : "Transcribe again"), systemImage: "arrow.clockwise") {
            transcribe(entry.clip)
        }
        Button(ui("Delete"), systemImage: "trash", role: .destructive) { deleting = [entry.id] }
    }

    private func metadata(for entry: LibraryRecording) -> String {
        let date = entry.clip.createdAt.map { date -> String in
            let calendar = Calendar.current
            let time = date.formatted(date: .omitted, time: .shortened)
            if calendar.isDateInToday(date) { return "\(ui("Today")), \(time)" }
            if calendar.isDateInYesterday(date) { return "\(ui("Yesterday")), \(time)" }
            if calendar.isDate(date, equalTo: .now, toGranularity: .year) {
                return date.formatted(.dateTime.day().month(.wide))
            }
            return date.formatted(date: .abbreviated, time: .omitted)
        }
        let folder = folders.first { $0.id == entry.folderID }?.name
        let tags = entry.tags.isEmpty ? nil : entry.tags.map { "#\($0)" }.joined(separator: " ")
        return [date, folder, tags].compactMap { $0 }.joined(separator: " · ")
    }

    private var folderList: some View {
        VStack(spacing: 0) {
            collectionRow(ui("All recordings"), symbol: "line.3.horizontal", count: recordings.count) { shelf = .all }
            NotebookRule()
            collectionRow(ui("library.noFolder"), symbol: "tray", count: recordings.filter { $0.folderID == nil }.count) { group = .folder(nil) }
            ForEach(folders) { folder in
                NotebookRule()
                collectionRow(folder.name, symbol: "folder", count: recordings.filter { $0.folderID == folder.id }.count) { group = .folder(folder.id) }
            }
        }
        .padding(.horizontal, 16)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: Metrics.cardRadius))
        .modifier(CollectionFooter {
            NotebookButton(ui("New folder"), icon: "plus", tone: .quiet) { sheet = .newFolder }
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 14))
                .overlay(RoundedRectangle(cornerRadius: 14).strokeBorder(Palette.border).allowsHitTesting(false))
                .disabled(model.busy)
        })
    }

    private var tagList: some View {
        VStack(alignment: .leading, spacing: 12) {
            if allTags.isEmpty {
                NotebookEmpty(symbol: "tag", title: ui("No tags yet"), subtitle: ui("Press and hold a recording to add a tag."))
            } else {
                VStack(spacing: 0) {
                    ForEach(allTags, id: \.self) { tag in
                        collectionRow("#\(tag)", symbol: "tag", count: recordings.filter { $0.tags.contains(tag) }.count) { group = .tag(tag) }
                        if tag != allTags.last { NotebookRule() }
                    }
                }
                .padding(.horizontal, 16)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: Metrics.cardRadius))
                Text(ui("Tags work across folders: a recording can have as many as you like.")).font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
            }
        }
    }

    private func collectionRow(_ name: String, symbol: String, count: Int, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: symbol).foregroundStyle(Palette.brand).accessibilityHidden(true)
                Text(name).font(PlexType.sans(17, .medium))
                Spacer()
                Text(count.formatted()).font(PlexType.mono(14, relativeTo: .subheadline)).foregroundStyle(Palette.inkMuted)
            }
            .frame(minHeight: 56)
            .contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .disabled(model.busy)
    }

    private func members(of group: Group) -> [LibraryRecording] {
        switch group {
        case let .folder(id): recordings.filter { $0.folderID == id }
        case let .tag(name): recordings.filter { $0.tags.contains(name) }
        }
    }

    /// The members left after the active chip.
    private func entries(in group: Group) -> [LibraryRecording] {
        let subset = members(of: group)
        switch group {
        case .folder: return tagFilter.map { tag in subset.filter { $0.tags.contains(tag) } } ?? subset
        case .tag: return folderFilter.map { id in subset.filter { $0.folderID == id } } ?? subset
        }
    }

    @ViewBuilder private func grouped(_ group: Group) -> some View {
        let subset = members(of: group)
        let filtered = entries(in: group)
        pageRow {
            ScrollView(.horizontal) {
                HStack(spacing: 8) {
                    switch group {
                    case .folder:
                        chip(ui("All"), active: tagFilter == nil) { tagFilter = nil }
                        ForEach(Set(subset.flatMap(\.tags)).sorted(), id: \.self) { tag in
                            chip("#\(tag)", active: tagFilter == tag) { tagFilter = tag }
                        }
                    case .tag:
                        chip(ui("All folders"), active: folderFilter == nil) { folderFilter = nil }
                        ForEach(folders.filter { folder in subset.contains { $0.folderID == folder.id } }) { folder in
                            chip(folder.name, active: folderFilter == folder.id) { folderFilter = folder.id }
                        }
                    }
                }
            }
            .scrollIndicators(.hidden)
        }
        if filtered.isEmpty { pageRow { NotebookEmpty(symbol: "waveform", title: ui("No recordings yet"), subtitle: "") } }
        else { recordingCard(filtered) }
    }

    private func chip(_ title: String, active: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title).font(PlexType.sans(15, .medium))
                .foregroundStyle(active ? Palette.brand : Palette.inkMuted)
                .padding(.horizontal, 14).frame(minHeight: 44)
                .background(active ? Palette.brandMuted : Palette.surfaceAlt, in: Capsule())
        }
        .buttonStyle(NotebookPress())
        .accessibilityAddTraits(active ? .isSelected : [])
    }

    @ViewBuilder private var searchResults: some View {
        if fetching { ProgressView(ui("Searching locally")) }
        else if !query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            if hits.isEmpty {
                NotebookEmpty(symbol: "magnifyingglass", title: ui("No results for “%@”", query),
                              subtitle: ui("Search looks in titles and in text already transcribed."))
            } else {
                Text(ui("%lld recordings", Int64(hits.count))).font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                VStack(spacing: 0) {
                    ForEach(hits) { hit in
                        Button { open(hit) } label: {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(hit.clip.displayTitle).font(PlexType.sans(17, .bold))
                                if let excerpt = hit.excerpt, let time = hit.timestamp {
                                    Text(clockText(time)).font(PlexType.mono(14)).foregroundStyle(Palette.inkMuted)
                                    Text(highlight(excerpt)).font(PlexType.sans(16)).lineLimit(textSize.isAccessibilitySize ? nil : 3)
                                }
                            }
                            .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 13)
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(NotebookPress())
                        if hit.id != hits.last?.id { NotebookRule() }
                    }
                }
                .padding(.horizontal, 16)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: Metrics.cardRadius))
            }
        }
    }

    private func highlight(_ excerpt: String) -> AttributedString {
        var displayed = AttributedString(excerpt)
        let tokens = query.split(whereSeparator: \.isWhitespace).map(String.init)
        for token in tokens {
            if let range = displayed.range(of: token, options: [.caseInsensitive, .diacriticInsensitive]) {
                displayed[range].backgroundColor = Palette.highlight
                displayed[range].foregroundColor = Palette.onHighlight
            }
        }
        return displayed
    }

    private func recoveryCard(_ draft: RecordingDraft) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Label(ui("One recording was not saved"), systemImage: "exclamationmark.circle")
                .font(PlexType.sans(17, .bold)).foregroundStyle(Palette.warning)
            Text(draft.duration.map { "\(draft.createdAt.formatted(date: .abbreviated, time: .shortened)) · \(clockText($0))" }
                 ?? ui("This recording is incomplete and cannot be opened."))
                .font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
            HStack {
                if draft.duration != nil { NotebookButton(ui("Save"), tone: .quiet, fillsWidth: false) { model.saveRecording(draft) } }
                NotebookButton(ui("Delete"), tone: .quiet, fillsWidth: false) { abandonedDraft = draft }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(16)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
        .disabled(model.busy)
    }

    private var dock: some View {
        VStack(spacing: 0) {
            NotebookRule()
            let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 12))
            layout {
                if selecting {
                    selectionAction(ui("Move"), symbol: "folder") { sheet = .move(selected) }
                    selectionAction(ui("Tag"), symbol: "tag") { sheet = .tags(selected) }
                    confirmsDeletion(selectionAction(ui("Delete"), symbol: "trash", color: Palette.danger) { deleting = selected }, when: selecting)
                } else {
                    NotebookButton(ui("Import"), icon: "square.and.arrow.down", tone: .secondary,
                                   fillsWidth: textSize.isAccessibilitySize, inset: 20, action: importAudio).disabled(model.busy || !model.available)
                    if !textSize.isAccessibilitySize { Spacer(minLength: 0) }
                    NotebookButton(ui("Record"), icon: "mic", fillsWidth: textSize.isAccessibilitySize,
                                   inset: 24, action: record).disabled(model.busy || !model.available)
                }
            }
            .padding(.horizontal, 8).padding(.top, 14).notebookColumn()
            if running {
                Text(ui("Record when the transcription finishes")).font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
                    .padding(.bottom, 5)
            }
        }
        .background(Palette.canvas)
    }

    private func selectionAction(_ title: String, symbol: String, color: Color = Palette.ink, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: symbol).font(.system(size: 21, weight: .medium)).frame(height: 24).accessibilityHidden(true)
                Text(title).font(PlexType.sans(14, .medium, relativeTo: .subheadline))
            }
            .foregroundStyle(color)
            .frame(maxWidth: .infinity, minHeight: Metrics.buttonHeight).contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .disabled(selected.isEmpty)
    }

    private var deleteQuestion: String {
        if deleting.count == 1, let clip = recordings.first(where: { deleting.contains($0.id) }) {
            return ui("Delete “%@”?", clip.clip.displayTitle)
        }
        return ui("Delete %lld recordings?", Int64(deleting.count))
    }

    private func update(_ change: () throws -> Void) {
        do { try change() } catch { model.error = error.localizedDescription }
    }

    private func search(_ text: String) async {
        guard !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else {
            fetching = false; hits = []; return
        }
        fetching = true
        do {
            try await Task.sleep(for: .milliseconds(150))
            let matches = try await model.searchLibrary(text)
            try Task.checkCancellation()
            hits = matches
            fetching = false
        } catch where Task.isCancelled { /* A newer query owns the view. */ }
        catch { model.error = error.localizedDescription; fetching = false }
    }
}

/// A List enlarges and spaces out label icons; this keeps the usual proportions.
private struct PageLabel: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 8) { configuration.icon; configuration.title }
    }
}

private struct CollectionFooter<Footer: View>: ViewModifier {
    @ViewBuilder let footer: () -> Footer
    func body(content: Content) -> some View { VStack(spacing: 14) { content; footer() } }
}
