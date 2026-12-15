import AmicoCore
import SwiftUI
import UIKit
import UniformTypeIdentifiers

struct VersionPicker: View {
    let model: Workstation
    let select: (Job) -> Void
    @State private var jobs: [Job] = []
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        SheetFrame(title: ui("Versions")) {
            Text(ui("Every transcription is kept. Choose which one to read."))
                .font(PlexType.sans(16)).foregroundStyle(Palette.inkMuted)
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

    var body: some View {
        SheetFrame(title: ui("New transcription"), canClose: !model.busy) {
            Text(ui("Keep the app open until the end. If you leave, resume from the last saved point."))
                .font(PlexType.sans(16)).foregroundStyle(Palette.inkMuted)
            EngineChoices(model: model, showStatus: true)
            if model.busy { PreparationProgress(model: model) }
            else if model.setup == nil {
                NotebookButton(ui("Download %@", model.engine.title), icon: "arrow.down.circle") { model.prepare() }
            } else {
                NotebookButton(ui("Transcribe"), icon: "waveform", action: start)
            }
            if !model.busy, let error = model.error { Text(error).font(PlexType.sans(15)).foregroundStyle(Palette.danger) }
        }.interactiveDismissDisabled(model.busy)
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
        do { try playback.play(from: start, through: seconds.upperBound) }
        catch { self.error = error.localizedDescription }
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

    var body: some View {
        NotebookDrawer(title: ui("Export"), detent: .height(490)) {
            VStack(spacing: 6) {
                ForEach([TranscriptFormat.txt, .srt, .json]) { item in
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
            if format == .txt {
                Toggle(ui("Include times"), isOn: $includeTimes).font(PlexType.sans(17)).padding(.horizontal, 4)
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
                    let data = try model.exportTranscript(as: .txt, includeTimes: format == .txt && includeTimes)
                    UIPasteboard.general.setItems([[UTType.plainText.identifier: String(decoding: data, as: UTF8.self)]], options: [.localOnly: true])
                    copied = true
                } catch { self.error = error.localizedDescription }
            }
            if let error { Text(error).foregroundStyle(Palette.danger) }
        }
    }

    private func title(_ item: TranscriptFormat) -> String {
        switch item { case .txt: "Text"; case .srt: "Subtitles"; case .json: "JSON" }
    }

    private func summary(_ item: TranscriptFormat) -> String {
        switch item {
        case .txt: "TXT file, to read or paste"
        case .srt: "SRT file, with the time of each line"
        case .json: "Compatible with AmicoScript desktop"
        }
    }
}

private struct SheetFrame<Content: View>: View {
    let title: String
    var canClose = true
    @ViewBuilder let content: () -> Content
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text(title).font(PlexType.sans(24, .bold, relativeTo: .title2)).accessibilityAddTraits(.isHeader)
                    content()
                }.notebookColumn().padding(.vertical, 12)
            }
            .notebookPage()
            .toolbar { ToolbarItem(placement: .cancellationAction) { Button(ui("Done")) { dismiss() }.disabled(!canClose) } }
        }.presentationDragIndicator(.visible).presentationCornerRadius(28)
    }
}
