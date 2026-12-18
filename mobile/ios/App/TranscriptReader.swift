import AmicoCore
import SwiftUI
import UIKit

struct TranscriptReader: View {
    enum Sheet: Identifiable {
        case more, versions, prepare, export, rename(Clip), correction(TranscriptSegment), speakers, speakerModel
        case note(ClipMoment), bookmarkName(ClipMoment)
        var id: String {
            switch self {
            case .more: "more"
            case .versions: "versions"
            case .prepare: "prepare"
            case .export: "export"
            case .rename: "rename"
            case .speakers: "speakers"
            case .speakerModel: "speakerModel"
            case let .correction(segment): "correction-\(segment.id)"
            case let .note(moment): "note-\(moment.id)"
            case let .bookmarkName(moment): "bookmark-\(moment.id)"
            }
        }
    }

    private struct SummaryRequest: Equatable { let jobID: UUID; let revision: Int }
    private static let summaryID = "summary"

    let model: Workstation
    @Bindable var playback: RecordingPlayback
    let focus: Int?
    let prepareOnAppear: Bool
    @State private var entered = false
    @State private var sheet: Sheet?
    @State private var sharing: NotebookShareFile?
    @State private var shareAfterSheet: NotebookShareFile?
    @State private var confirmAfterSheet = false
    @State private var confirmingDelete = false
    @State private var deleteOnExit: UUID?
    @State private var expanded = false
    @State private var follow = true
    @State private var finding = false
    @State private var term = ""
    @State private var currentMatch = 0
    @State private var error: String?
    @State private var summaryRequest: SummaryRequest?
    @State private var summaryFailure: (request: SummaryRequest, declined: Bool)?
    @State private var revealingSummary = false
    @State private var filter: ReaderFilter = .all
    @State private var summaryExpanded = false
    @FocusState private var searchFocus: Bool
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.verticalSizeClass) private var verticalSizeClass
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.scenePhase) private var scenePhase

    private var running: Bool { model.phase == .transcribing || model.phase == .warmLoad || model.phase == .pausing }
    private var titleRequest: UUID? {
        guard scenePhase == .active, !model.busy, model.job?.isComplete == true else { return nil }
        return model.job?.id
    }
    private var summaryTarget: SummaryRequest? {
        guard let id = titleRequest, let revision = model.job?.summaryRevision else { return nil }
        return SummaryRequest(jobID: id, revision: revision)
    }
    private var activeSummaryRequest: SummaryRequest? { summaryRequest == summaryTarget ? summaryRequest : nil }
    private var duration: Double { model.clip?.duration ?? 0 }
    private var currentLine: Int? { model.segments.last(where: { $0.start <= playback.position })?.id }
    /// Bookmarks and notes by the line they map to at this moment, for this run's boundaries.
    private var momentsByLine: [Int: [ClipMoment]] { MomentLines.byLine(model.moments, in: model.segments) }
    private var showsFilter: Bool { !running && !model.segments.isEmpty }
    private var voicesToConfirm: Int? {
        guard !running, model.job?.isComplete == true, let labels = model.speakers, labels.voices.count > 1, !labels.confirmed
        else { return nil }
        return labels.voices.count
    }
    /// The segment of each match, once per occurrence.
    private var matches: [Int] {
        guard !term.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        return model.segments.flatMap { segment in
            allRanges(for: term, in: segment.text).map { _ in segment.id }
        }
    }

    var body: some View {
        let beside = verticalSizeClass == .compact && !textSize.isAccessibilitySize && duration > 0 && !running
        let layout = beside ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
        let requestedTitle = titleRequest
        let requestedSummary = activeSummaryRequest
        layout {
            if duration > 0, !running {
                playerHeader(compact: expanded && !beside)
                    .frame(width: beside ? 310 : nil)
            }
            transcriptDrawer(beside: beside)
        }
        .background(Palette.audioField.ignoresSafeArea(edges: [.top, .horizontal]))
        .background(Palette.canvas.ignoresSafeArea())
        .navigationTitle(model.clip?.displayTitle ?? ui("Recordings"))
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(Palette.audioField(in: colorScheme), for: .navigationBar)
        .toolbarBackground(.visible, for: .navigationBar)
        .toolbarColorScheme(.dark, for: .navigationBar)
        .tint(.white)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Text(model.clip?.displayTitle ?? ui("Recordings")).font(PlexType.sans(17, .bold, relativeTo: .headline))
                    .foregroundStyle(.white).lineLimit(1).accessibilityAddTraits(.isHeader)
            }
            ToolbarItem(placement: .topBarTrailing) {
                NotebookIcon(symbol: "ellipsis", title: ui("More actions"), color: .white) { sheet = .more }.disabled(model.busy)
                    .confirmationDialog(ui("Delete “%@”?", model.clip?.displayTitle ?? ""), isPresented: $confirmingDelete, titleVisibility: .visible) {
                        Button(ui("Delete recording"), role: .destructive) { deleteOnExit = model.clip?.id; dismiss() }
                    } message: { Text(ui("The audio and its transcripts will disappear from this iPhone. This cannot be undone.")) }
            }
        }
        .sheet(item: $sheet, onDismiss: {
            if confirmAfterSheet { confirmAfterSheet = false; confirmingDelete = true }
            if let file = shareAfterSheet {
                shareAfterSheet = nil
                Task { @MainActor in await Task.yield(); sharing = file }
            }
        }) { value in
            switch value {
            case .more: moreSheet
            case .versions:
                VersionPicker(model: model) { version in
                    model.openVersion(version)
                    sheet = nil
                }
            case .prepare:
                NewTranscriptionSheet(model: model) {
                    playback.pause()
                    follow = true
                    sheet = nil
                    model.start(resume: false)
                }
            case .export:
                TranscriptExportSheet(model: model) { file in
                    shareAfterSheet = file
                    sheet = nil
                }
            case let .rename(clip):
                OrganizationEditor(content: .rename(clip), model: model)
            case let .correction(segment):
                CorrectionSheet(model: model, segment: segment, playback: playback)
            case let .note(moment):
                MomentNoteEditor(model: model, moment: moment, caption: caption(for: moment))
            case let .bookmarkName(moment):
                BookmarkNameEditor(model: model, moment: moment, caption: caption(for: moment))
            case .speakers:
                if let labels = model.speakers { SpeakerReview(model: model, playback: playback, draft: labels) }
            case .speakerModel:
                NotebookDrawer(title: ui("Speaker labels"), detent: .medium, canClose: !model.busy) {
                    SpeakerModelCard(model: model)
                    if let message = model.error { Text(message).foregroundStyle(Palette.danger) }
                    if model.speakerReady {
                        NotebookButton(ui("Separate voices")) { sheet = nil; separateVoices() }.disabled(model.busy)
                    }
                }.interactiveDismissDisabled(model.busy)
            }
        }
        .sheet(item: $sharing) { NotebookActivity(file: $0) }
        .task(id: requestedTitle) {
            guard let requestedTitle, !Task.isCancelled else { return }
            await model.suggestTitle(for: requestedTitle)
        }
        .task(id: requestedSummary) {
            if let requestedSummary, !Task.isCancelled { await generateSummary(requestedSummary) }
        }
        .onChange(of: summaryTarget) { _, target in
            if summaryRequest != target { summaryRequest = nil }
            if summaryFailure?.request != target { summaryFailure = nil }
        }
        .onDisappear {
            summaryRequest = nil
            playback.close()
            // Deleting clears the open recording, so wait until the reader is off screen.
            if let id = deleteOnExit {
                deleteOnExit = nil
                do { try model.delete([id]) } catch { model.error = error.localizedDescription }
            }
        }
    }

    private func transcriptDrawer(beside: Bool) -> some View {
        ScrollViewReader { reader in
            VStack(spacing: 0) {
                if duration > 0, !running, !beside { drawerHandle }
                if showsFilter {
                    ReaderFilterRow(filter: $filter, count: model.moments.count, voices: voicesToConfirm) { sheet = .speakers }
                        .frame(maxWidth: Metrics.maximumContentWidth).padding(.horizontal, 16)
                        .frame(maxWidth: .infinity).padding(.top, beside ? 12 : 0).padding(.bottom, 4)
                }
                ScrollView {
                    LazyVStack(alignment: .leading, spacing: 4) {
                        if let error = error ?? model.error { notice(error) }
                        if filter == .marked && showsFilter {
                            markedList(reader)
                        } else {
                        if finding { findBar(reader) }
                        if running || model.job?.isComplete == false { runCard.padding(.bottom, 6) }
                        if model.segments.isEmpty { emptyText }
                        else if !running, model.job?.isComplete == true {
                            speakerBanner
                            summarySection(reader).id(Self.summaryID).padding(.bottom, 8)
                        }
                        let marks = momentsByLine
                        ForEach(model.segments) { segment in line(segment, moments: marks[segment.id] ?? []).id(segment.id) }
                        if model.phase == .transcribing {
                            VStack(alignment: .leading, spacing: 10) {
                                ForEach([0, 1, 2], id: \.self) { i in
                                    RoundedRectangle(cornerRadius: 5).fill(Palette.surfaceAlt)
                                        .frame(maxWidth: i == 2 ? 224 : nil).frame(height: 13)
                                }
                            }.padding(.top, 14).accessibilityHidden(true)
                        }
                        }
                    }
                    .frame(maxWidth: Metrics.maximumContentWidth).padding(.horizontal, 16)
                    .frame(maxWidth: .infinity).padding(.bottom, 12)
                    .padding(.top, (beside && !showsFilter) || running ? 16 : 8)
                }
                .scrollDismissesKeyboard(.interactively)
                .onScrollPhaseChange { _, phase in
                    if phase == .interacting { follow = false }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .foregroundStyle(Palette.ink)
            .tint(Palette.brand)
            .task {
                // A fresh reading starts at the top, where the summary is.
                if !entered, let line = focus ?? (playback.position > 0 ? currentLine : nil) {
                    await Task.yield()
                    reader.scrollTo(line, anchor: focus == nil ? .center : .top)
                    if focus != nil { follow = false }
                }
                if prepareOnAppear, !entered { sheet = .prepare }
                if !entered { entered = true }
            }
            .onChange(of: currentLine) { _, value in
                if follow, !running, let value { scroll(reader, to: value, anchor: .center) }
            }
            .onChange(of: follow) { _, value in
                if value, !running, let currentLine { scroll(reader, to: currentLine, anchor: .center) }
            }
            .onChange(of: revealingSummary) { _, value in
                guard value else { return }
                follow = false
                filter = .all
                summaryExpanded = true
                scroll(reader, to: Self.summaryID, anchor: .top)
                revealingSummary = false
            }
            .onChange(of: model.segments.last?.id) { _, value in
                if follow, model.phase == .transcribing, let value { scroll(reader, to: value, anchor: .bottom) }
            }
            .onChange(of: model.phase) { old, new in
                if new == .transcribing { follow = true }
                if (old == .transcribing || old == .pausing) && new == .idle {
                    UIAccessibility.post(notification: .announcement, argument: ui(model.job?.isComplete == true ? "Transcription complete" : "Transcription stopped"))
                }
            }
            .onChange(of: finding) { _, value in if value { filter = .all } }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if running { pauseDock }
                else if filter == .marked, showsFilter {
                    if !model.moments.isEmpty { MomentExportButton(action: exportMoments) }
                }
                else if let jobID = titleRequest, !playback.isPlaying, let title = model.titleSuggestions[jobID],
                        let clip = model.clip, title.caseInsensitiveCompare(clip.displayTitle) != .orderedSame {
                    titleSuggestion(title, jobID: jobID)
                        .frame(maxWidth: .infinity, alignment: .leading).padding(10)
                        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
                        .notebookColumn().padding(.vertical, 8).background(Palette.canvas)
                }
                else if !follow, playback.isPlaying, currentLine != nil {
                    NotebookButton(ui("Back to the current line"), tone: .secondary) { follow = true }
                        .notebookColumn().padding(.vertical, 8).background(Palette.canvas)
                }
            }
            // Behind the bottom dock too, so the export fade blends into the panel.
            .background(Palette.canvas, in: UnevenRoundedRectangle(topLeadingRadius: 28,
                bottomLeadingRadius: beside ? 28 : 0, topTrailingRadius: beside ? 0 : 28))
        }
    }

    private func titleSuggestion(_ title: String, jobID: UUID) -> some View {
        HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 3) {
                Text(ui("Suggested title")).font(PlexType.sans(13, .medium)).foregroundStyle(Palette.inkMuted)
                Text(verbatim: title).font(PlexType.sans(16, .bold)).foregroundStyle(Palette.ink)
            }
            Spacer(minLength: 0)
            NotebookButton(ui("Use title"), tone: .secondary, fillsWidth: false) {
                do { try model.useSuggestedTitle(for: jobID) }
                catch { self.error = error.localizedDescription }
            }
            NotebookIcon(symbol: "xmark", title: ui("Dismiss suggested title")) { model.dismissSuggestedTitle(for: jobID) }
        }
    }

    /// The summary opens the page as a card above the first line: two lines until "Show all".
    @ViewBuilder private func summarySection(_ reader: ScrollViewProxy) -> some View {
        if let summary = model.job?.summary, summary.hasContent {
            let heading = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) :
                AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 8))
            VStack(alignment: .leading, spacing: 6) {
                heading {
                    Text(ui("Summary").localizedUppercase).font(PlexType.sans(13, .bold, relativeTo: .footnote)).tracking(0.26)
                        .foregroundStyle(Palette.inkMuted)
                        .frame(maxWidth: .infinity, alignment: .leading).accessibilityAddTraits(.isHeader)
                    Text(ui("Made on this iPhone")).font(PlexType.sans(12, relativeTo: .caption)).foregroundStyle(Palette.inkMuted)
                }
                if summaryExpanded {
                    if let notes = summary.notes {
                        if notes.isPartial {
                            Text(ui("Some passages couldn’t be summarized on this iPhone."))
                                .font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
                        }
                        ForEach(Array(notes.points.enumerated()), id: \.offset) { _, point in
                            summaryPoint(point, reader: reader)
                        }
                    } else if let text = summary.text {
                        Text(verbatim: text).font(PlexType.sans(15)).lineSpacing(6).textSelection(.enabled)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    }
                } else {
                    Text(verbatim: summary.notes.map { $0.points.map(\.text).joined(separator: " ") } ?? summary.text ?? "")
                        .font(PlexType.sans(15)).lineSpacing(6).lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                if activeSummaryRequest != nil || summaryFailure != nil {
                    summaryRow
                } else if summaryExpanded, RecordingSummaries.isAvailable, let target = summaryTarget {
                    NotebookButton(ui("Regenerate summary"), tone: .secondary, fillsWidth: false) {
                        startSummary(target)
                    }.disabled(model.busy)
                }
                Button { withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) { summaryExpanded.toggle() } } label: {
                    Text(ui(summaryExpanded ? "Show less" : "Show all")).font(PlexType.sans(15, .bold))
                        .foregroundStyle(Palette.brand).frame(minHeight: Metrics.minimumTarget, alignment: .leading)
                        .contentShape(Rectangle())
                }.buttonStyle(NotebookPress()).padding(.vertical, -10)
            }
            .foregroundStyle(Palette.ink).padding(.horizontal, 16).padding(.vertical, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: Metrics.cardRadius))
        } else if activeSummaryRequest != nil || summaryFailure != nil || RecordingSummaries.isAvailable {
            VStack(spacing: 0) {
                summaryRow.frame(minHeight: Metrics.buttonHeight)
                NotebookRule()
            }
            .padding(.horizontal, 12).padding(.bottom, 6)
        }
    }

    private func summaryPoint(_ point: SummaryPoint, reader: ScrollViewProxy) -> some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) :
            AnyLayout(HStackLayout(alignment: .top, spacing: 12))
        return layout {
            Button {
                follow = true
                play(at: point.start)
                scroll(reader, to: point.sourceSegmentID, anchor: .center)
            } label: {
                Text(clockText(point.start)).font(PlexType.mono(14, .medium, relativeTo: .subheadline))
                    .foregroundStyle(Palette.brand)
                    .frame(minWidth: 44, minHeight: 44, alignment: .leading)
                    .contentShape(Rectangle())
            }
            .buttonStyle(NotebookPress()).disabled(model.busy)
            .accessibilityLabel(ui("Play from %@", spokenTime(point.start)))
            VStack(alignment: .leading, spacing: 4) {
                if point.isExcerpt {
                    Text(ui("Transcript excerpt")).font(PlexType.sans(13, .medium)).foregroundStyle(Palette.inkMuted)
                }
                Text(verbatim: point.text).font(PlexType.sans(15)).lineSpacing(6).textSelection(.enabled)
            }
            .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 8)
        }
    }

    @ViewBuilder private var summaryRow: some View {
        if activeSummaryRequest != nil {
            summaryStatus(ui("Generating summary…"), action: ui("Cancel")) { summaryRequest = nil } icon: {
                ProgressView().accessibilityHidden(true)
            }
        } else if summaryFailure?.declined == true {
            Text(ui("Apple Intelligence declined to summarize this transcript."))
                .font(PlexType.sans(17)).foregroundStyle(Palette.ink)
                .frame(maxWidth: .infinity, alignment: .leading).padding(.vertical, 12)
        } else if summaryFailure != nil {
            summaryStatus(ui("Couldn’t generate a summary."), action: ui("Try again")) {
                if let summaryTarget { startSummary(summaryTarget) }
            } icon: {
                Image(systemName: "exclamationmark.circle").foregroundStyle(Palette.danger).accessibilityHidden(true)
            }
        } else {
            let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 2)) :
                AnyLayout(HStackLayout(spacing: 8))
            Button { if let summaryTarget { startSummary(summaryTarget) } } label: {
                HStack(spacing: 12) {
                    Image(systemName: "text.alignleft").font(.system(size: 19, weight: .medium))
                        .frame(width: 24).accessibilityHidden(true)
                    layout {
                        Text(ui("Generate summary")).font(PlexType.sans(17, .bold))
                            .frame(maxWidth: .infinity, alignment: .leading)
                        Text(ui("On this iPhone")).font(PlexType.sans(14, relativeTo: .subheadline)).foregroundStyle(Palette.inkMuted)
                    }
                }
                .multilineTextAlignment(.leading).foregroundStyle(Palette.brand)
                .frame(minHeight: Metrics.buttonHeight).contentShape(Rectangle())
            }
            .buttonStyle(NotebookPress())
        }
    }

    private func summaryStatus<Icon: View>(_ message: String, action: String, perform: @escaping () -> Void,
                                           @ViewBuilder icon: () -> Icon) -> some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) :
            AnyLayout(HStackLayout(spacing: 8))
        return HStack(spacing: 12) {
            icon().frame(width: 24)
            layout {
                Text(message).font(PlexType.sans(17)).foregroundStyle(Palette.ink)
                    .frame(maxWidth: .infinity, alignment: .leading)
                NotebookButton(action, tone: .quiet, fillsWidth: false, inset: 0, action: perform)
            }
        }
    }

    private func startSummary(_ target: SummaryRequest) {
        summaryFailure = nil
        summaryRequest = target
    }

    private func generateSummary(_ request: SummaryRequest) async {
        defer { if !Task.isCancelled, summaryRequest == request { summaryRequest = nil } }
        do { try await model.generateSummary(for: request.jobID, revision: request.revision) }
        catch is CancellationError { }
        catch {
            if !Task.isCancelled, request == summaryTarget {
                summaryFailure = (request, (error as? TranscriptSummarizer.Issue) == .declined)
            }
        }
    }

    private var drawerHandle: some View {
        Button { setExpanded(!expanded) } label: {
            Capsule().fill(Palette.mark).frame(width: 38, height: 5)
                .frame(maxWidth: .infinity, alignment: .center).padding(.top, 8)
                .frame(height: 44, alignment: .top).contentShape(Rectangle())
        }
        .buttonStyle(NotebookPress())
        .accessibilityLabel(ui(expanded ? "Collapse transcript" : "Expand transcript"))
        .simultaneousGesture(DragGesture(minimumDistance: 12).onEnded { value in
            if abs(value.translation.height) >= 20 { setExpanded(value.translation.height < 0) }
        })
    }

    private func setExpanded(_ value: Bool) {
        if reduceMotion { expanded = value }
        else { withAnimation(.easeInOut(duration: 0.2)) { expanded = value } }
    }

    private func line(_ segment: TranscriptSegment, moments: [ClipMoment]) -> some View {
        let active = currentLine == segment.id
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4)) :
            AnyLayout(HStackLayout(alignment: .firstTextBaseline, spacing: 12))
        let labels = model.speakers
        let voice = labels?.assignments[segment.id]
        let speaker = voice.flatMap { labels?.displayName($0) }
        let bookmark = moments.first(where: \.bookmarked)
        let hasNote = moments.contains(where: \.hasNote)
        let markers = textSize.isAccessibilitySize ? AnyLayout(HStackLayout(spacing: 6)) : AnyLayout(VStackLayout(alignment: .leading, spacing: 6))
        let nameColor = voice.flatMap { labels?.names[$0] } == "" ? Palette.inkMuted : Palette.brand
        return Button {
            follow = true
            play(at: segment.start)
        } label: {
            layout {
                VStack(alignment: .leading, spacing: 6) {
                    Text(clockText(segment.start)).font(PlexType.mono(14, active ? .bold : .regular, relativeTo: .subheadline))
                        .fixedSize(horizontal: true, vertical: false)
                        .foregroundStyle(active ? Palette.brand : Palette.inkMuted)
                    if bookmark != nil || hasNote {
                        markers {
                            if bookmark != nil {
                                Image(systemName: "bookmark.fill").font(.system(size: 13, weight: .medium)).foregroundStyle(Palette.brand)
                            }
                            if hasNote {
                                Image(systemName: "pencil").font(.system(size: 13, weight: .semibold)).foregroundStyle(Palette.inkMuted)
                            }
                        }.accessibilityHidden(true)
                    }
                }
                .frame(minWidth: duration >= 3_600 ? 58 : 40, alignment: .leading)
                VStack(alignment: .leading, spacing: 2) {
                    if speaker != nil || bookmark?.name != nil {
                        (Text(speaker ?? "").font(PlexType.sans(13, .bold, relativeTo: .footnote)).foregroundStyle(speaker == nil ? Palette.brand : nameColor)
                         + Text(verbatim: bookmark?.name.map { speaker == nil ? $0 : " · \($0)" } ?? "")
                            .font(PlexType.sans(13, .medium, relativeTo: .footnote)).foregroundStyle(Palette.brand))
                    }
                    Text(highlighted(segment)).font(PlexType.sans(18)).lineSpacing(5).foregroundStyle(Palette.ink)
                }
            }
            .multilineTextAlignment(.leading)
            .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, 12).padding(.vertical, 10)
            .background(active ? Palette.brandMuted : .clear, in: RoundedRectangle(cornerRadius: 14))
            .contentShape(RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(NotebookPress()).disabled(model.busy)
        .accessibilityLabel(lineLabel(segment, speaker: speaker, bookmark: bookmark, hasNote: hasNote))
        .accessibilityHint(ui("Play from %@", spokenTime(segment.start)))
        .accessibilityAddTraits(active ? .isSelected : [])
        .contextMenu {
            if !model.busy {
                lineMomentActions(segment, moments: moments)
                Button(ui("Correct line"), systemImage: "character.cursor.ibeam") { sheet = .correction(segment) }
                if let labels, !labels.voices.isEmpty {
                    Menu(ui("Choose another voice"), systemImage: "person.2") {
                        ForEach(labels.voices, id: \.self) { choice in
                            Button(labels.displayName(choice)) {
                                var updated = labels
                                updated.reassign(segment, to: choice)
                                do { try model.saveSpeakers(updated) } catch { self.error = error.localizedDescription }
                            }.disabled(choice == voice)
                        }
                    }
                }
            }
        }
    }

    private func lineLabel(_ segment: TranscriptSegment, speaker: String?, bookmark: ClipMoment?, hasNote: Bool) -> String {
        var parts = [speaker.map { "\($0): \(segment.text)" } ?? segment.text]
        if let bookmark {
            if let name = bookmark.name { parts.append(name) }
            parts.append(ui(hasNote ? "Bookmarked, has note" : "Bookmarked"))
        } else if hasNote {
            parts.append(ui("Has note"))
        }
        return parts.joined(separator: ", ")
    }

    /// Bookmark and note actions for a line. A line can hold more than one moment after a new transcription.
    @ViewBuilder private func lineMomentActions(_ segment: TranscriptSegment, moments: [ClipMoment]) -> some View {
        let bookmarks = moments.filter(\.bookmarked)
        let noted = moments.first(where: \.hasNote)
        if bookmarks.isEmpty {
            Button(ui("Add bookmark"), systemImage: "bookmark") {
                guard let clip = model.clip else { return }
                var moment = noted ?? ClipMoment(clipID: clip.id, at: segment.start, bookmarked: true)
                moment.bookmarked = true
                save(moment)
            }
        } else {
            Button(ui("Remove bookmark"), systemImage: "bookmark.slash") {
                for var moment in bookmarks { moment.bookmarked = false; save(moment) }
            }
        }
        Button(ui(noted == nil ? "Write a note" : "Edit note"), systemImage: "pencil") {
            guard let clip = model.clip else { return }
            sheet = .note(noted ?? bookmarks.first ?? ClipMoment(clipID: clip.id, at: segment.start, bookmarked: false))
        }
        if let bookmark = bookmarks.first {
            Button(ui("Rename bookmark"), systemImage: "textformat") { sheet = .bookmarkName(bookmark) }
        }
    }

    /// The same actions from a card, for that one moment.
    @ViewBuilder private func cardActions(_ moment: ClipMoment) -> some View {
        if !model.busy {
            Button(ui(moment.hasNote ? "Edit note" : "Write a note"), systemImage: "pencil") { sheet = .note(moment) }
            if moment.bookmarked {
                Button(ui("Rename bookmark"), systemImage: "textformat") { sheet = .bookmarkName(moment) }
                Button(ui("Remove bookmark"), systemImage: "bookmark.slash") {
                    var updated = moment
                    updated.bookmarked = false
                    save(updated)
                }
            }
            if moment.hasNote {
                Button(ui("Delete note"), systemImage: "trash", role: .destructive) {
                    var updated = moment
                    updated.note = nil
                    save(updated)
                }
            }
        }
    }

    private func save(_ moment: ClipMoment) {
        do { try model.saveMoment(moment) } catch { self.error = error.localizedDescription }
    }

    /// Bookmarks and notes in time order. Tapping one returns to the transcript and plays from its line.
    @ViewBuilder private func markedList(_ reader: ScrollViewProxy) -> some View {
        if model.moments.isEmpty {
            NotebookEmpty(symbol: "bookmark", title: ui("No bookmarks or notes yet"),
                          subtitle: ui("Press and hold a line to add a bookmark or write a note."))
        } else {
            VStack(spacing: 8) {
                ForEach(model.moments) { moment in
                    let segment = MomentLines.segment(for: moment.at, in: model.segments)
                    let time = segment?.start ?? moment.at
                    Button { jump(to: moment, line: segment, reader: reader) } label: {
                        MomentCard(moment: moment, line: segment, speaker: segment.flatMap(model.speakerName(for:)))
                    }
                    .buttonStyle(NotebookPress()).disabled(model.busy)
                    .accessibilityElement(children: .combine)
                    .accessibilityHint(ui("Play from %@", spokenTime(time)))
                    .contextMenu { cardActions(moment) }
                }
            }
            // Room to scroll the last card above the floating export button.
            .padding(.bottom, 24)
        }
    }

    private func jump(to moment: ClipMoment, line: TranscriptSegment?, reader: ScrollViewProxy) {
        filter = .all
        follow = true
        play(at: line?.start ?? moment.at)
        guard let id = line?.id else { return }
        Task { @MainActor in
            await Task.yield()
            reader.scrollTo(id, anchor: .center)
        }
    }

    private func caption(for moment: ClipMoment) -> String {
        let segment = MomentLines.segment(for: moment.at, in: model.segments)
        return [clockText(segment?.start ?? moment.at), segment.flatMap(model.speakerName(for:))]
            .compactMap { $0 }.joined(separator: " · ")
    }

    private func exportMoments() {
        do {
            let label = "\(model.clip?.id.uuidString.prefix(8) ?? "recording")-bookmarks-and-notes"
            sharing = try .make(model.exportMoments(), extension: "md", label: label)
        } catch { self.error = error.localizedDescription }
    }

    @ViewBuilder private var speakerBanner: some View {
        if model.phase == .separatingVoices {
            HStack {
                ProgressView(ui("Separating voices on this device"))
                Spacer()
                Button(ui("Cancel")) { model.stop() }
            }.padding(12)
        } else if model.speakers == nil && !model.busy {
            speakerOffer(ui("Speaker labels"), nil, ui(model.speakerReady ? "Separate voices" : "Download speaker model")) {
                if model.speakerReady { separateVoices() } else { sheet = .speakerModel }
            }
        }
    }

    private func speakerOffer(_ title: String, _ detail: String?, _ action: String, perform: @escaping () -> Void) -> some View {
        Button(action: perform) {
            HStack(spacing: 12) {
                Image(systemName: "person.2").foregroundStyle(Palette.brand).accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(title).font(PlexType.sans(16, .medium))
                    if let detail { Text(detail).font(PlexType.sans(13)).foregroundStyle(Palette.inkMuted) }
                }.frame(maxWidth: .infinity, alignment: .leading)
                Text(action).font(PlexType.sans(15, .bold)).foregroundStyle(Palette.brand)
            }.multilineTextAlignment(.leading).padding(12).frame(minHeight: 52)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
        }.buttonStyle(NotebookPress()).disabled(model.busy)
    }

    private func separateVoices() { playback.pause(); model.separateVoices() }

    private func play(at time: Double? = nil) {
        guard !model.busy else { return }
        playback.select(model.audioURL)
        playback.play(from: time) { self.error = $0.localizedDescription }
    }

    @ViewBuilder private var runCard: some View {
        if running {
            VStack(alignment: .leading, spacing: 12) {
                if model.phase == .warmLoad {
                    ProgressView(ui("Preparing the model")).font(PlexType.sans(17, .medium))
                } else if let job = model.job {
                    let value = job.completedSeconds / job.duration
                    let arrangement = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading)) : AnyLayout(HStackLayout(alignment: .firstTextBaseline))
                    arrangement {
                        Text(value.formatted(.percent.precision(.fractionLength(0))))
                            .font(PlexType.sans(28, .bold, relativeTo: .title))
                        Text(ui("%@ of %@", clockText(job.completedSeconds), clockText(job.duration)))
                            .font(PlexType.mono(14)).foregroundStyle(Palette.inkMuted)
                            .frame(maxWidth: .infinity, alignment: textSize.isAccessibilitySize ? .leading : .trailing)
                    }
                    NotebookProgress(value: value, track: Palette.surface)
                }
                Text(ui("Keep the app open. Each finished part is already saved.")).font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
            }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
                .background(Palette.brandMuted, in: RoundedRectangle(cornerRadius: 16)).padding(.horizontal, 8)
        } else if let job = model.job, !job.isComplete {
            VStack(alignment: .leading, spacing: 10) {
                Label(ui("Stopped at %@", clockText(job.completedSeconds)), systemImage: "pause.circle")
                    .font(PlexType.sans(21, .bold, relativeTo: .title2)).foregroundStyle(Palette.warning)
                Text(pauseText(job.stopReason)).font(PlexType.sans(16)).foregroundStyle(Palette.inkMuted)
                if job.checkpointVersion != TranscriptionRunner.checkpointVersion {
                    NotebookButton(ui("Transcribe again")) { sheet = .prepare }
                } else if model.setup != nil {
                    NotebookButton(ui("Resume from %@", clockText(job.completedSeconds)), icon: "play.circle") {
                        playback.pause(); follow = true; model.start(resume: true)
                    }
                } else {
                    NotebookButton(ui("Download %@", model.engine.title)) { sheet = .prepare }
                }
            }.padding(16).frame(maxWidth: .infinity, alignment: .leading)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16)).padding(.horizontal, 8)
        }
    }

    private func pauseText(_ reason: RunStopReason?) -> String {
        switch reason {
        case .background: ui("The app left the foreground. The text below is saved.")
        case .user: ui("You paused it. The text below is saved.")
        case .failed: ui("Something went wrong. The text below is saved.")
        case nil: ui("The text so far is saved.")
        }
    }

    @ViewBuilder private var emptyText: some View {
        if model.job?.isComplete == true {
            NotebookEmpty(symbol: "waveform.slash", title: ui("I found no words"),
                          subtitle: ui("This can happen when the voice is far away or covered by noise. Listen again or try the other model."))
            NotebookButton(ui("Try the other model"), tone: .secondary) {
                model.selectEngine(model.engine == .whisper ? .parakeet : .whisper)
                sheet = .prepare
            }.padding(.horizontal, 8)
        } else if model.job == nil && !running {
            NotebookEmpty(symbol: "waveform", title: ui("Not transcribed"), subtitle: ui("Keep the app open until the end. If you leave, resume from the last saved point."))
            NotebookButton(ui("Transcribe"), icon: "waveform") { sheet = .prepare }.padding(.horizontal, 8)
        }
    }

    private var pauseDock: some View {
        NotebookButton(ui(model.phase == .pausing ? "Pausing" : "Pause transcription"), tone: .secondary) { model.stop() }
            .disabled(model.phase == .pausing).notebookColumn().padding(.vertical, 12).background(Palette.canvas)
    }

    private func playerHeader(compact: Bool) -> some View {
        VStack(spacing: compact ? 4 : 8) {
            Text(ui("%@ of %@", clockText(playback.position), clockText(duration)))
                .font(PlexType.mono(14)).foregroundStyle(Palette.onAudioFieldMuted)
            if compact {
                HStack(spacing: 12) {
                    FieldPlayButton(isPlaying: playback.isPlaying, diameter: 44, action: togglePlayback)
                    waveform(height: 44)
                    exportButton
                }
            } else {
                waveform(height: 64)
                if textSize.isAccessibilitySize {
                    VStack(spacing: 2) {
                        HStack(spacing: 8) { backButton; playButton; forwardButton }
                        HStack { rateButton; Spacer(); exportButton }
                    }
                } else {
                    HStack(spacing: 0) {
                        rateButton; Spacer(minLength: 0)
                        HStack(spacing: 8) { backButton; playButton; forwardButton }
                        Spacer(minLength: 0); exportButton
                    }
                }
            }
        }.notebookColumn().padding(.top, 4).padding(.bottom, compact ? 10 : 16)
            .foregroundStyle(.white).disabled(model.busy)
    }

    private func waveform(height: CGFloat) -> some View {
        PlaybackWaveform(url: model.audioURL, seconds: 0...duration, position: playback.position, seek: seek)
            .frame(height: height)
    }

    private func seek(to position: Double) {
        follow = true
        playback.seek(to: min(duration, max(0, position)))
    }

    private func togglePlayback() {
        if playback.isPlaying { playback.pause() }
        else { follow = true; play() }
    }

    private var rateButton: some View {
        Menu {
            ForEach([Float(1), 1.25, 1.5, 2], id: \.self) { rate in
                Button(rate.formatted() + "×") { playback.setRate(rate) }
            }
        } label: {
            Text(playback.rate.formatted() + "×").font(PlexType.sans(17, .bold))
                .frame(minWidth: 44, minHeight: 44).foregroundStyle(.white)
        }
        .accessibilityLabel(ui("Playback speed, %@ times", playback.rate.formatted()))
    }

    private var backButton: some View { skipButton(-15, title: ui("Back 15 seconds")) }
    private var forwardButton: some View { skipButton(15, title: ui("Forward 15 seconds")) }

    private func skipButton(_ delta: Double, title: String) -> some View {
        Button { seek(to: playback.position + delta) } label: {
            Text(delta < 0 ? "−15" : "+15").font(PlexType.sans(17, .bold)).foregroundStyle(.white)
                .frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
        }.buttonStyle(NotebookPress()).accessibilityLabel(title)
    }

    private var playButton: some View {
        FieldPlayButton(isPlaying: playback.isPlaying, diameter: 64, action: togglePlayback)
    }

    private var exportButton: some View {
        NotebookIcon(symbol: "square.and.arrow.up", title: ui("Export"), color: .white) { sheet = .export }
            .disabled(model.segments.isEmpty)
    }

    private var moreSheet: some View {
        let hasVersions = model.versions().count > 1
        let hasSummary = model.job?.summary?.hasContent == true
        let canGenerateSummary = summaryTarget != nil && activeSummaryRequest == nil
            && summaryFailure?.declined != true && RecordingSummaries.isAvailable
        let canReviewVoices = model.speakers?.voices.isEmpty == false
        let rows = (model.segments.isEmpty ? 0 : 2) + (hasVersions ? 1 : 0) + (hasSummary || canGenerateSummary ? 1 : 0) + (canReviewVoices ? 1 : 0) + 3
        return NotebookDrawer(title: model.clip?.displayTitle ?? "", subtitle: clipSummary,
                              detent: .height(CGFloat(132 + rows * 53))) {
            VStack(spacing: 0) {
                if !model.segments.isEmpty {
                    NotebookDrawerAction(title: ui("Find in text"), symbol: "magnifyingglass") {
                        sheet = nil
                        finding = true
                        searchFocus = true
                    }
                    NotebookRule()
                    if let segment = model.segments.first(where: { $0.id == currentLine }) ?? model.segments.first {
                        NotebookDrawerAction(title: ui("Correct the current line"), symbol: "pencil") { sheet = .correction(segment) }
                        NotebookRule()
                    }
                }
                if let clip = model.clip {
                    NotebookDrawerAction(title: ui("Rename"), symbol: "character.cursor.ibeam") { sheet = .rename(clip) }
                    NotebookRule()
                }
                if hasVersions {
                    NotebookDrawerAction(title: ui("Versions"), symbol: "clock.arrow.circlepath") { sheet = .versions }
                    NotebookRule()
                }
                if hasSummary {
                    NotebookDrawerAction(title: ui("Read summary"), symbol: "text.alignleft") {
                        sheet = nil
                        revealingSummary = true
                    }
                    NotebookRule()
                } else if canGenerateSummary, let target = summaryTarget {
                    NotebookDrawerAction(title: ui("Generate summary"), symbol: "text.alignleft") {
                        sheet = nil
                        startSummary(target)
                        revealingSummary = true
                    }
                    NotebookRule()
                }
                if canReviewVoices {
                    NotebookDrawerAction(title: ui("Who’s speaking?"), symbol: "person.2") { sheet = .speakers }
                    NotebookRule()
                }
                NotebookDrawerAction(title: ui(model.job == nil ? "Transcribe" : "Transcribe again"), symbol: "arrow.clockwise") { sheet = .prepare }
                NotebookRule()
                NotebookDrawerAction(title: ui("Delete"), symbol: "trash", role: .destructive) {
                    confirmAfterSheet = true
                    sheet = nil
                }
            }
            .padding(.horizontal, 16)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: Metrics.cardRadius))
        }
    }

    private var clipSummary: String {
        [model.clip?.createdAt?.formatted(date: .abbreviated, time: .shortened), clockText(duration),
         model.job?.options.engine.title].compactMap { $0 }.joined(separator: " · ")
    }

    private func notice(_ message: String) -> some View {
        HStack {
            Label(message, systemImage: "exclamationmark.circle").font(PlexType.sans(15)).foregroundStyle(Palette.danger)
            Spacer(minLength: 0)
            NotebookIcon(symbol: "xmark", title: ui("Close")) { error = nil; model.error = nil }
        }.padding(.horizontal, 12)
    }

    private func findBar(_ reader: ScrollViewProxy) -> some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack {
                TextField(ui("Find in text"), text: $term).focused($searchFocus).font(PlexType.sans(17))
                    .padding(.horizontal, 12).frame(height: 46).background(Palette.surfaceAlt, in: RoundedRectangle(cornerRadius: 13))
                NotebookIcon(symbol: "xmark", title: ui("Close search")) { finding = false; term = "" }
            }
            HStack {
                let size = matches.count
                Text(ui("%lld of %lld in this recording", Int64(size == 0 ? 0 : currentMatch + 1), Int64(size)))
                    .font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
                Spacer()
                NotebookIcon(symbol: "chevron.up", title: ui("Previous result")) { moveMatch(-1, reader) }.disabled(size == 0)
                NotebookIcon(symbol: "chevron.down", title: ui("Next result")) { moveMatch(1, reader) }.disabled(size == 0)
            }
        }.padding(.horizontal, 8)
            .onChange(of: term) { _, _ in
                currentMatch = 0
                follow = false
                if let first = matches.first { scroll(reader, to: first, anchor: .center) }
            }
    }

    private func moveMatch(_ delta: Int, _ reader: ScrollViewProxy) {
        let hits = matches
        guard !hits.isEmpty else { return }
        currentMatch = (currentMatch + delta + hits.count) % hits.count
        follow = false
        scroll(reader, to: hits[currentMatch], anchor: .center)
    }

    private func scroll(_ reader: ScrollViewProxy, to id: some Hashable, anchor: UnitPoint) {
        if reduceMotion { reader.scrollTo(id, anchor: anchor) }
        else { withAnimation(.easeInOut(duration: 0.2)) { reader.scrollTo(id, anchor: anchor) } }
    }

    private func highlighted(_ segment: TranscriptSegment) -> AttributedString {
        var body = AttributedString()
        guard finding, !term.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return AttributedString(segment.text) }
        let text = segment.text
        var start = text.startIndex
        for range in allRanges(for: term, in: text) {
            body.append(AttributedString(String(text[start..<range.lowerBound])))
            var match = AttributedString(String(text[range])); match.backgroundColor = Palette.highlight; match.foregroundColor = Palette.onHighlight
            body.append(match)
            start = range.upperBound
        }
        body.append(AttributedString(String(text[start...])))
        return body
    }

    private func allRanges(for needle: String, in text: String) -> [Range<String.Index>] {
        var found: [Range<String.Index>] = []
        var start = text.startIndex
        while start < text.endIndex,
              let range = text.range(of: needle, options: [.caseInsensitive, .diacriticInsensitive], range: start..<text.endIndex),
              range.upperBound > start {
            found.append(range)
            start = range.upperBound
        }
        return found
    }
}
