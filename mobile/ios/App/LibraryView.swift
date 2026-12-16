import AmicoCore
import SwiftUI

struct RecordingLibrary: View {
    private enum TitlePlace { case page, bar }

    let model: Workstation
    let open: (LibraryHit) -> Void
    let transcribe: (Clip) -> Void
    let settings: () -> Void
    let importAudio: () -> Void
    let record: () -> Void
    let recover: (RecordingDraft) -> Void

    @State private var filter: LibraryFilter?
    /// Which of the two titles the filter menu hangs from.
    @State private var filtering: TitlePlace?
    @State private var newFolderAfterMenu = false
    /// The page title has scrolled away, so a compact bar replaces it.
    @State private var scrolled = false
    @State private var searchRevealed = false
    @State private var today = Date.now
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

    private var recordings: [LibraryRecording] { model.library?.recordings ?? [] }
    private var folders: [RecordingFolder] { model.library?.folders ?? [] }
    private var visible: [LibraryRecording] { filter.map { recordings.filter($0.includes) } ?? recordings }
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
                if searchRevealed && !selecting { pageRow { searchLink } }
                if let filter, !selecting { pageRow { filterChip(filter) } }
                library
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .environment(\.defaultMinListRowHeight, 1)
        .contentMargins(.top, 12, for: .scrollContent)
        .contentMargins(.bottom, 16, for: .scrollContent)
        .onScrollGeometryChange(for: CGFloat.self) { $0.contentOffset.y + $0.contentInsets.top } action: { _, offset in
            let past = offset > 48
            if scrolled != past { withAnimation(.easeOut(duration: 0.15)) { scrolled = past } }
            if offset < -50, !searchRevealed, !searching, !selecting, !model.busy, !recordings.isEmpty {
                withAnimation { searchRevealed = true }
            }
        }
        .sensoryFeedback(.selection, trigger: searchRevealed) { _, revealed in revealed }
        .overlay(alignment: .top) { if scrolled && !searching && !selecting { compactBar } }
        .onGeometryChange(for: CGFloat.self) { $0.size.width } action: { width = $0 }
        .scrollDismissesKeyboard(.interactively)
        .toolbar(.hidden, for: .navigationBar)
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if !searching { dock }
        }
        .notebookPage()
        .task(id: query) { await search(query) }
        .onReceive(NotificationCenter.default.publisher(for: .NSCalendarDayChanged).receive(on: RunLoop.main)) { _ in today = .now }
        .onChange(of: recordings.map(\.tags)) {
            // The last recording with this tag is gone, and the tag with it.
            if case .tag = filter, visible.isEmpty { filter = nil }
        }
        .onChange(of: recordings.count) { before, now in
            // A filter must not hide the recording that was just added.
            if now > before { filter = nil }
        }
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
            if searching {
                Text(filterTitle).font(PlexType.sans(30, .bold, relativeTo: .largeTitle)).accessibilityAddTraits(.isHeader)
            } else {
                titleButton(.page)
                Spacer(minLength: 0)
                HStack(spacing: 0) { tools }
            }
        }
    }

    private var compactBar: some View {
        HStack(spacing: 0) {
            titleButton(.bar)
            Spacer(minLength: 0)
            NotebookIcon(symbol: "magnifyingglass", title: ui("Search transcripts"), action: startSearch).disabled(model.busy)
            tools
        }
        .dynamicTypeSize(...DynamicTypeSize.accessibility1)
        .frame(maxWidth: Metrics.maximumContentWidth).padding(.horizontal, Metrics.gutter)
        .frame(maxWidth: .infinity)
        .background { Palette.canvas.ignoresSafeArea(edges: .top) }
        .overlay(alignment: .bottom) { NotebookRule() }
        .transition(.opacity)
    }

    /// The title is the filter: it names what the list shows and opens the choices.
    private func titleButton(_ place: TitlePlace) -> some View {
        let large = place == .page
        return Button { filtering = place } label: {
            HStack(spacing: large ? 8 : 5) {
                Text(filterTitle).tracking(large ? -0.6 : 0).lineLimit(large ? 2 : 1).multilineTextAlignment(.leading)
                Image(systemName: "chevron.down").font(.system(size: large ? 16 : 11, weight: .bold)).accessibilityHidden(true)
            }
            .font(PlexType.sans(large ? 30 : 17, .bold, relativeTo: large ? .largeTitle : .headline))
            .frame(minHeight: Metrics.minimumTarget).contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .disabled(model.busy)
        .accessibilityAddTraits(.isHeader)
        .accessibilityHint(ui("Filters by folder or tag"))
        .popover(isPresented: Binding(get: { filtering == place }, set: { if !$0, filtering == place { filtering = nil } }),
                 attachmentAnchor: .rect(.bounds), arrowEdge: .top) {
            LibraryFilterMenu(library: model.library, current: filter) { choice in
                filter = choice
                searchRevealed = false
                filtering = nil
            } newFolder: {
                newFolderAfterMenu = true
                filtering = nil
            }
            .onDisappear {
                // A drawer cannot open until the menu has closed.
                if newFolderAfterMenu { newFolderAfterMenu = false; sheet = .newFolder }
            }
        }
    }

    @ViewBuilder private var tools: some View {
        NotebookIcon(symbol: "plus", title: ui("Import"), action: importAudio)
            .disabled(model.busy || !model.available)
        Menu {
            Button(ui("Search"), systemImage: "magnifyingglass", action: startSearch).disabled(recordings.isEmpty)
            Button(ui("Select"), systemImage: "checklist") { selecting = true }.disabled(visible.isEmpty)
            Button(ui("Settings"), systemImage: "slider.horizontal.3", action: settings)
        } label: {
            Image(systemName: "ellipsis").font(.system(size: 21, weight: .medium)).foregroundStyle(Palette.ink)
                .frame(minWidth: Metrics.minimumTarget, minHeight: Metrics.minimumTarget).contentShape(Rectangle())
        }
        .accessibilityLabel(ui("More actions"))
        .disabled(model.busy)
    }

    private func startSearch() { searching = true; searchFocus = true }

    private func filterChip(_ filter: LibraryFilter) -> some View {
        Button { withAnimation { self.filter = nil } } label: {
            HStack(spacing: 8) {
                Image(systemName: filter.symbol)
                Text(ui("%lld recordings", Int64(visible.count))).font(PlexType.sans(16, .medium))
                Image(systemName: "xmark").font(.system(size: 12, weight: .bold))
            }
            .foregroundStyle(Palette.brand)
            .padding(.horizontal, 16).frame(minHeight: Metrics.minimumTarget)
            .background(Palette.brandMuted, in: Capsule())
        }
        .buttonStyle(NotebookPress())
        .disabled(model.busy)
        .accessibilityLabel(ui("Remove filter %@", filterTitle))
    }

    private var selectionHeader: some View {
        let visible = Set(visible.map(\.id))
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

    private var filterTitle: String {
        switch filter {
        case .folder(let id): folders.first(where: { $0.id == id })?.name ?? ui("library.noFolder")
        case .tag(let name): "#\(name)"
        case nil: ui("Recordings")
        }
    }

    private var searchLink: some View {
        Button(action: startSearch) {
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

    @ViewBuilder private var library: some View {
        if !selecting {
            ForEach(model.pendingRecordings) { draft in pageRow { recoveryCard(draft) } }
            ForEach(model.unreadableShares) { entry in pageRow { unreadableShareCard(entry) } }
        }
        if visible.isEmpty && (filter != nil || (model.pendingRecordings.isEmpty && model.unreadableShares.isEmpty)) {
            pageRow {
                NotebookEmpty(symbol: "waveform", title: ui("No recordings yet"),
                              subtitle: filter == nil ? ui("Record something now, share audio from another app, or import a file.") : "")
            }
        }
        // The recording in progress stays on top, above the days.
        let active = running ? visible.filter { $0.id == model.clip?.id } : []
        recordingCard(active, in: nil)
        let sections = RecordingSection.group(visible.filter { entry in !active.contains { $0.id == entry.id } }, now: today)
        ForEach(sections) { section in
            let first = active.isEmpty && section.id == sections.first?.id
            Text(heading(of: section.period))
                .font(PlexType.sans(15, .medium, relativeTo: .subheadline)).foregroundStyle(Palette.inkMuted)
                .accessibilityAddTraits(.isHeader)
                .frame(maxWidth: .infinity, alignment: .leading)
                .listRowInsets(EdgeInsets(top: first ? 0 : 18, leading: margin + 16, bottom: 8, trailing: margin + 16))
                .listRowSeparator(.hidden)
                .listRowBackground(Color.clear)
            recordingCard(section.recordings, in: section.period)
        }
    }

    private func heading(of period: RecordingPeriod) -> String {
        switch period {
        case .today: ui("Today")
        case .yesterday: ui("Yesterday")
        case .undated: ui("No date")
        case let .month(start):
            (Calendar.current.isDate(start, equalTo: today, toGranularity: .year)
                ? start.formatted(.dateTime.month(.wide)) : start.formatted(.dateTime.month(.wide).year())).localizedCapitalized
        }
    }

    private func recordingCard(_ entries: [LibraryRecording], in period: RecordingPeriod?) -> some View {
        ForEach(entries) { entry in
            let top = entry.id == entries.first?.id ? Metrics.cardRadius : 0
            let bottom = entry.id == entries.last?.id ? Metrics.cardRadius : 0
            confirmsDeletion(recordingRow(entry, in: period), when: !selecting && deleting == [entry.id])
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

    private func recordingRow(_ entry: LibraryRecording, in period: RecordingPeriod?) -> some View {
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
                        details(of: entry, in: period)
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

    /// Date, folder and tags. Under Today and Yesterday the heading already says the day.
    private func details(of entry: LibraryRecording, in period: RecordingPeriod?) -> some View {
        let large = textSize.isAccessibilitySize
        let layout = large ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) : AnyLayout(HStackLayout(spacing: 8))
        return layout {
            if let date = entry.clip.createdAt {
                Text(when(date, in: period)).foregroundStyle(Palette.inkMuted).fixedSize(horizontal: !large, vertical: false)
            }
            if let folder = folders.first(where: { $0.id == entry.folderID }) {
                HStack(spacing: 5) {
                    Image(systemName: "folder").font(.system(size: 11, weight: .semibold)).accessibilityHidden(true)
                    Text(folder.name).font(PlexType.sans(14, .medium, relativeTo: .subheadline)).lineLimit(1)
                }
                .padding(.horizontal, 8).padding(.vertical, 3)
                .background(Palette.surfaceAlt, in: RoundedRectangle(cornerRadius: 8))
                .layoutPriority(1)
            }
            if !entry.tags.isEmpty {
                Text(entry.tags.map { "#\($0)" }.joined(separator: " "))
                    .font(PlexType.sans(14, .medium, relativeTo: .subheadline))
                    .foregroundStyle(Palette.brand).lineLimit(large ? nil : 1)
            }
        }
        .font(PlexType.sans(14, relativeTo: .subheadline))
    }

    private func when(_ date: Date, in period: RecordingPeriod?) -> String {
        if period == .today || period == .yesterday { return date.formatted(date: .omitted, time: .shortened) }
        if Calendar.current.isDate(date, equalTo: today, toGranularity: .year) { return date.formatted(.dateTime.day().month(.wide)) }
        return date.formatted(date: .abbreviated, time: .omitted)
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
            let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout(spacing: 8))
            layout {
                if draft.canResume { NotebookButton(ui("Resume"), tone: .secondary, fillsWidth: false) { recover(draft) } }
                if draft.duration != nil { NotebookButton(ui("Save"), tone: .quiet, fillsWidth: false) { model.saveRecording(draft) } }
                NotebookButton(ui("Delete"), tone: .quiet, fillsWidth: false) { abandonedDraft = draft }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading).padding(16)
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
        .disabled(model.busy)
    }

    private func unreadableShareCard(_ entry: SharedAudioInbox.Entry) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            Label(ui("Shared audio could not be opened"), systemImage: "waveform.slash")
                .font(PlexType.sans(17, .bold)).foregroundStyle(Palette.warning)
            Text(entry.name).font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
            NotebookButton(ui("Remove shared copy"), tone: .quiet, fillsWidth: false) { model.removeSharedCopy(entry) }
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
                    Button(action: record) {
                        Image(systemName: "mic").font(.system(size: 29, weight: .medium)).foregroundStyle(.white)
                            .frame(width: 72, height: 72).background(Palette.brandFill, in: Circle()).contentShape(Circle())
                    }
                    .buttonStyle(NotebookPress())
                    .disabled(model.busy || !model.available)
                    .accessibilityLabel(ui("Record"))
                    .accessibilityShowsLargeContentViewer { Label(ui("Record"), systemImage: "mic") }
                }
            }
            .padding(.horizontal, 8).padding(.top, selecting ? 14 : 12).notebookColumn()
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
            let searched = Set(visible.map(\.id))
            hits = matches.filter { searched.contains($0.id) }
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
