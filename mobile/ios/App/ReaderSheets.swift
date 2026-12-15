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
    let listen: (Double) -> Void
    @State private var text = ""
    @State private var error: String?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        SheetFrame(title: ui("Correct line")) {
            Text(clockText(segment.start)).font(PlexType.mono(14)).foregroundStyle(Palette.inkMuted)
            TextEditor(text: $text).font(PlexType.sans(18)).foregroundStyle(Palette.ink)
                .scrollContentBackground(.hidden).frame(minHeight: 116)
                .padding(8).background(Palette.surface, in: RoundedRectangle(cornerRadius: 13))
                .accessibilityLabel(ui("Line text"))
            NotebookButton(ui("Listen again from %@", clockText(segment.start)), icon: "play.circle", tone: .secondary) { listen(segment.start) }
            NotebookButton(ui("Save")) { apply(text) }.disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
            if segment.edited == true { NotebookButton(ui("Restore original"), tone: .quiet) { apply(nil) } }
            if let error { Text(error).foregroundStyle(Palette.danger) }
        }.task { text = segment.text }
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
        SheetFrame(title: ui("Export")) {
            VStack(spacing: 0) {
                ForEach([TranscriptFormat.txt, .srt, .json]) { item in
                    Button { format = item; copied = false } label: {
                        HStack(alignment: .top, spacing: 12) {
                            Image(systemName: format == item ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(format == item ? Palette.brand : Palette.mark).accessibilityHidden(true)
                            VStack(alignment: .leading, spacing: 3) {
                                Text(ui(title(item))).font(PlexType.sans(17, .bold))
                                Text(ui(summary(item))).font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                            }.frame(maxWidth: .infinity, alignment: .leading)
                        }.padding(14).contentShape(Rectangle())
                    }.buttonStyle(NotebookPress()).accessibilityAddTraits(format == item ? .isSelected : [])
                    if item != .json { NotebookRule().padding(.horizontal, 14) }
                }
            }.background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
            if format == .txt {
                Toggle(ui("Include times"), isOn: $includeTimes).font(PlexType.sans(17)).padding(12)
                    .background(Palette.surface, in: RoundedRectangle(cornerRadius: 13))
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
