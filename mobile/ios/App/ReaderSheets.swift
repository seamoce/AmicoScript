import AmicoCore
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct VersionPicker: View {
    let model: Workstation
    let select: (Job) -> Void
    @State private var jobs: [Job] = []

    var body: some View {
        NotebookDrawer(title: ui("Versions"), subtitle: ui("Every transcription is kept. Choose which one to read."), detent: .height(320)) {
            VStack(alignment: .leading, spacing: 0) {
                ForEach(jobs) { job in
                    Button { select(job) } label: {
                        HStack {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(job.options.engine.title).font(PlexType.sans(17, .bold))
                                Text(ui(job.isComplete ? "Complete" : "Stopped at %@", clockText(job.completedSeconds)))
                                    .font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                            }
                            Spacer()
                            if model.job?.id == job.id { Image(systemName: "checkmark").foregroundStyle(Palette.brand).accessibilityHidden(true) }
                        }.padding(.vertical, 12).contentShape(Rectangle())
                    }.buttonStyle(NotebookPress()).accessibilityAddTraits(model.job?.id == job.id ? .isSelected : [])
                    if job.id != jobs.last?.id { NotebookRule() }
                }
            }.padding(.horizontal, 16).background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
        }.task { jobs = model.versions() }
    }
}

struct NewTranscriptionSheet: View {
    let model: Workstation
    let start: () -> Void
    @State private var preparing = false
    @State private var people: [String] = []
    @State private var peopleError: String?

    var body: some View {
        NotebookDrawer(title: ui("New transcription"), subtitle: model.clip?.displayTitle, detent: .height(590), canClose: !model.busy) {
            Text(ui("Keep the app open until the end. If you leave, resume from the last saved point."))
                .font(PlexType.sans(16)).foregroundStyle(Palette.inkMuted)
            PeopleChips(people: $people).disabled(model.busy)
            EngineChoices(model: model, showStatus: true)
            if model.setup == nil {
                NotebookButton(ui("Download %@", model.engine.title), icon: "arrow.down.circle") {
                    preparing = model.prepare()
                }.disabled(model.busy || !model.available)
            } else {
                NotebookButton(ui("Transcribe"), icon: "waveform") {
                    if let id = model.clip?.id, !people.isEmpty || model.people(for: id) != nil {
                        do { try model.savePeople(people, for: id) }
                        catch { peopleError = error.localizedDescription; return }
                    }
                    start()
                }.disabled(model.busy)
            }
            if let peopleError { Text(peopleError).foregroundStyle(Palette.danger) }
            if !model.busy, let error = model.error { Text(error).font(PlexType.sans(15)).foregroundStyle(Palette.danger) }
        }
        .task { people = model.clip.flatMap { model.people(for: $0.id) } ?? [] }
        .onChange(of: people) { _, names in
            if let id = model.clip?.id {
                do { try model.savePeople(names, for: id) }
                catch { peopleError = error.localizedDescription }
            }
        }
        .interactiveDismissDisabled(model.busy)
        .fullScreenCover(isPresented: $preparing) {
            ModelPreparation(model: model, close: { preparing = false }, later: { preparing = false }, ready: { preparing = false })
        }
    }
}

struct CorrectionSheet: View {
    let model: Workstation
    let segment: TranscriptSegment
    let playback: RecordingPlayback
    @State private var text = ""
    @State private var error: String?
    @FocusState private var editing: Bool
    @Environment(\.dismiss) private var dismiss
    @Environment(\.dynamicTypeSize) private var textSize

    private var seconds: ClosedRange<Double> {
        let duration = model.clip?.duration ?? 0
        let start = min(duration, max(0, segment.start))
        return start...max(start, min(duration, segment.end))
    }

    var body: some View {
        VStack(spacing: 0) {
            header
            VStack(alignment: .leading, spacing: 10) {
                Text(clockText(segment.start)).font(PlexType.mono(14, .bold)).foregroundStyle(Palette.brand)
                TextEditor(text: $text).font(PlexType.sans(20)).foregroundStyle(Palette.ink)
                    .scrollContentBackground(.hidden).focused($editing)
                    .accessibilityLabel(ui("Line text"))
                if let error { Text(error).font(PlexType.sans(15)).foregroundStyle(Palette.danger) }
                if segment.edited == true { NotebookButton(ui("Restore original"), tone: .quiet) { apply(nil) } }
            }.frame(maxWidth: Metrics.maximumContentWidth, alignment: .leading).padding(20)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background {
                    UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28)
                        .fill(Palette.canvas).ignoresSafeArea(edges: .bottom)
                }
                .tint(Palette.brand)
        }
        .defaultFocus($editing, true)
        .presentationDetents([.large])
        .presentationDragIndicator(.visible)
        .presentationCornerRadius(28)
        .presentationBackground(Palette.audioField)
        .onAppear {
            text = segment.text
            playback.select(model.audioURL)
            playback.pause()
            playback.seek(to: seconds.lowerBound)
        }
        .onDisappear { playback.pause() }
    }

    private var header: some View {
        VStack(spacing: 8) {
            let arrangement = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(spacing: 0)) : AnyLayout(HStackLayout(spacing: 12))
            arrangement {
                Button(ui("Cancel")) { dismiss() }.frame(minHeight: 44)
                Text(ui("Correct line")).accessibilityAddTraits(.isHeader)
                    .frame(maxWidth: .infinity).multilineTextAlignment(.center)
                Button(ui("Save")) { apply(text) }.frame(minHeight: 44)
                    .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            }.font(PlexType.sans(17, .bold)).buttonStyle(NotebookPress())
            HStack(spacing: 14) {
                FieldPlayButton(isPlaying: playback.isPlaying, diameter: 48, action: togglePreview)
                PlaybackWaveform(url: model.audioURL, seconds: seconds, position: playback.position, seek: playback.seek)
                    .frame(height: 48)
            }.disabled(seconds.upperBound <= seconds.lowerBound || model.audioURL == nil)
        }.notebookColumn().padding(.top, 20).padding(.bottom, 14).foregroundStyle(.white).tint(.white)
    }

    private func togglePreview() {
        if playback.isPlaying { playback.pause(); return }
        let position = playback.position
        let start = position >= seconds.lowerBound && position < seconds.upperBound ? position : seconds.lowerBound
        playback.play(from: start, through: seconds.upperBound) { self.error = $0.localizedDescription }
    }

    private func apply(_ value: String?) {
        do { try model.correct(segment, text: value); dismiss() }
        catch { self.error = error.localizedDescription }
    }
}

struct TranscriptExportSheet: View {
    let model: Workstation
    let share: (NotebookShareFile) -> Void
    @State private var format = TranscriptFormat.txt
    @State private var includeTimes = true
    @State private var copied = false
    @State private var error: String?

    private var formats: [TranscriptFormat] {
        #if AMICOSCRIPT_JSON_TRANSCRIPT_EXPORT
        [.txt, .markdown, .srt, .json]
        #else
        [.txt, .markdown, .srt]
        #endif
    }

    private var supportsTimes: Bool { format == .txt || format == .markdown }

    var body: some View {
        NotebookDrawer(title: ui("Export"), detent: .height(formats.count > 3 ? 565 : 490)) {
            VStack(spacing: 6) {
                ForEach(formats) { item in
                    Button { format = item; copied = false } label: {
                        HStack(alignment: .top, spacing: 12) {
                            VStack(alignment: .leading, spacing: 3) {
                                Text(ui(title(item))).font(PlexType.sans(17, .bold))
                                Text(ui(summary(item))).font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                            }.frame(maxWidth: .infinity, alignment: .leading)
                            Image(systemName: format == item ? "largecircle.fill.circle" : "circle")
                                .foregroundStyle(format == item ? Palette.brand : Palette.mark).accessibilityHidden(true)
                        }.padding(14).contentShape(Rectangle())
                    }.buttonStyle(NotebookPress()).accessibilityAddTraits(format == item ? .isSelected : [])
                        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
                }
            }
            if supportsTimes {
                Toggle(ui("Include times"), isOn: $includeTimes).font(PlexType.sans(17)).padding(.horizontal, 4)
                    .onChange(of: includeTimes) { copied = false }
                    .frame(minHeight: 44)
            }
            NotebookButton(ui("Share"), icon: "square.and.arrow.up") {
                do {
                    let label = "\(model.engine.rawValue)-\(model.job?.id.uuidString.prefix(8) ?? "run")-transcript"
                    share(try .make(model.exportTranscript(as: format, includeTimes: includeTimes), extension: format.rawValue, label: label))
                } catch { self.error = error.localizedDescription }
            }
            NotebookButton(ui(copied ? "Text copied" : "Copy text"), icon: "doc.on.doc", tone: .secondary) {
                do {
                    let data = try model.exportTranscript(as: .txt, includeTimes: supportsTimes && includeTimes)
                    UIPasteboard.general.setItems([[UTType.plainText.identifier: String(decoding: data, as: UTF8.self)]], options: [.localOnly: true])
                    copied = true
                } catch { self.error = error.localizedDescription }
            }
            if let error { Text(error).foregroundStyle(Palette.danger) }
        }
    }

    private func title(_ item: TranscriptFormat) -> String {
        switch item { case .txt: "Text"; case .markdown: "Markdown"; case .srt: "Subtitles"; case .json: "JSON" }
    }

    private func summary(_ item: TranscriptFormat) -> String {
        switch item {
        case .txt: "TXT file, to read or paste"
        case .markdown: "MD file, for notes and writing apps"
        case .srt: "SRT file, with the time of each line"
        case .json: "Compatible with AmicoScript desktop"
        }
    }
}
