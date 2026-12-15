import AmicoCore
import SwiftUI
import UIKit

enum NotebookAppearance: String, CaseIterable, Identifiable {
    case system, light, dark

    var id: Self { self }
    var title: String {
        switch self {
        case .system: ui("System")
        case .light: ui("Light")
        case .dark: ui("Dark")
        }
    }
    var symbol: String {
        switch self {
        case .system: "circle.lefthalf.filled"
        case .light: "sun.max"
        case .dark: "moon"
        }
    }
    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
}

struct NotebookSettings: View {
    @Binding var appearance: NotebookAppearance
    let models: () -> Void
    let diagnostics: () -> Void
    let welcome: () -> Void
    let about: () -> Void

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                NotebookSettingsGroup(title: ui("Appearance")) {
                    ForEach(NotebookAppearance.allCases) { option in
                        Button { appearance = option } label: {
                            NotebookSettingsRow(title: option.title, symbol: option.symbol,
                                                indicator: appearance == option ? .selected : .none)
                        }
                        .buttonStyle(NotebookPress())
                        .accessibilityAddTraits(appearance == option ? .isSelected : [])
                        if option != NotebookAppearance.allCases.last { NotebookRule() }
                    }
                }

                NotebookSettingsGroup(title: ui("Transcription")) {
                    row(ui("Models"), symbol: "cpu", action: models)
                    NotebookRule()
                    row(ui("Diagnostics"), symbol: "waveform.path.ecg", action: diagnostics)
                }
                NotebookSettingsGroup(title: ui("AmicoScript")) {
                    row(ui("Welcome"), symbol: "hand.wave", action: welcome)
                    NotebookRule()
                    row(ui("About"), symbol: "info.circle", action: about)
                }
            }.padding(.vertical, 16).notebookColumn()
        }
        .notebookPage().notebookBar(ui("Settings"))
    }

    private func row(_ title: String, symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            NotebookSettingsRow(title: title, symbol: symbol)
        }.buttonStyle(NotebookPress())
    }
}

struct NotebookSettingsGroup<Content: View>: View {
    let title: String
    @ViewBuilder var content: Content

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text(title).font(PlexType.sans(15, .medium)).foregroundStyle(Palette.inkMuted)
                .accessibilityAddTraits(.isHeader)
            VStack(spacing: 0) { content }
                .padding(.horizontal, 16)
                .background(Palette.surface, in: RoundedRectangle(cornerRadius: Metrics.cardRadius))
        }
    }
}

struct NotebookSettingsRow: View {
    enum Indicator { case navigation, external, selected, none }

    let title: String
    let symbol: String
    var detail: String? = nil
    var indicator: Indicator = .navigation

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: symbol).font(.system(size: 19, weight: .medium))
                .foregroundStyle(Palette.brand).frame(width: 24).accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text(title).font(PlexType.sans(17, .medium)).foregroundStyle(Palette.ink)
                if let detail { Text(detail).font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted) }
            }.frame(maxWidth: .infinity, alignment: .leading)
            if let trailingSymbol {
                Image(systemName: trailingSymbol).font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(indicator == .selected ? Palette.brand : Palette.inkMuted).accessibilityHidden(true)
            }
        }.padding(.vertical, 8).frame(minHeight: 54).contentShape(Rectangle())
    }

    private var trailingSymbol: String? {
        switch indicator {
        case .navigation: "chevron.right"
        case .external: "arrow.up.right"
        case .selected: "checkmark"
        case .none: nil
        }
    }
}

struct NotebookModels: View {
    let model: Workstation
    @State private var removal: Engine?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                EngineChoices(model: model, showStatus: true)
                if model.busy { PreparationProgress(model: model) }
                else if model.setup == nil {
                    NotebookButton(ui("Download %@", model.engine.title), icon: "arrow.down.circle") { model.prepare() }
                } else {
                    NotebookButton(ui("Remove model"), icon: "trash", tone: .secondary) { removal = model.engine }
                }
                if !model.busy, let error = model.error { Text(error).font(PlexType.sans(15)).foregroundStyle(Palette.danger) }
            }.padding(.vertical, 16).notebookColumn()
        }
        .notebookPage().notebookBar(ui("Models"))
        .confirmationDialog(ui("Remove %@?", removal?.title ?? ""), isPresented: Binding(
            get: { removal != nil }, set: { if !$0 { removal = nil } }
        ), titleVisibility: .visible, presenting: removal) { engine in
            Button(ui("Remove model"), role: .destructive) { model.removeModel(engine) }
        } message: { _ in Text(ui("Transcripts are kept. To use it again you will have to download it again.")) }
    }
}

struct EngineChoices: View {
    let model: Workstation
    var showStatus = false

    var body: some View {
        VStack(spacing: 0) {
            ForEach(Engine.allCases) { engine in
                Button { model.error = nil; model.selectEngine(engine) } label: {
                    HStack(alignment: .top, spacing: 12) {
                        Image(systemName: model.engine == engine ? "checkmark.circle.fill" : "circle")
                            .font(.system(size: 22)).foregroundStyle(model.engine == engine ? Palette.brand : Palette.mark)
                            .accessibilityHidden(true)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(engine.title).font(PlexType.sans(17, .bold))
                            Text(ui(engine == .whisper ? "More reliable on short notes in several languages." : "Fastest on long recordings. 25 European languages."))
                                .font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                            if showStatus {
                                if model.modelSetup(engine) != nil {
                                    Text(ui(model.engine == engine ? "In use, ready offline" : "Ready offline"))
                                        .font(PlexType.sans(14, .medium)).foregroundStyle(Palette.good)
                                } else {
                                    Text(ui("Not downloaded")).font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
                                }
                            }
                        }
                    }.frame(maxWidth: .infinity, alignment: .leading).padding(16).contentShape(Rectangle())
                }.buttonStyle(NotebookPress()).disabled(model.busy)
                    .accessibilityAddTraits(model.engine == engine ? .isSelected : [])
                if engine != Engine.allCases.last { NotebookRule().padding(.horizontal, 16) }
            }
        }
        .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
    }
}

struct PreparationProgress: View {
    let model: Workstation

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            switch model.phase {
            case let .downloading(value):
                Text(ui("Downloading %@", model.engine.title)).font(PlexType.sans(24, .bold, relativeTo: .title2))
                NotebookProgress(value: value, track: Palette.surface)
                Text(value.formatted(.percent.precision(.fractionLength(0)))).font(PlexType.mono(15))
                Text(ui("The network is only needed now. Keep the app open."))
            case .firstLoad:
                ProgressView(ui("Preparing it for this iPhone")).font(PlexType.sans(17, .medium))
                Text(ui("This happens only the first time and can take a while. Keep the app open."))
            default:
                ProgressView(ui("Pausing"))
            }
            NotebookButton(ui("Cancel"), tone: .secondary) { model.stop() }.disabled(model.phase == .pausing)
        }.font(PlexType.sans(15)).frame(maxWidth: .infinity, alignment: .leading).padding(16)
            .background(Palette.brandMuted, in: RoundedRectangle(cornerRadius: 16))
    }
}

struct NotebookWelcome: View {
    let model: Workstation
    var allowsSetup = true
    let done: () -> Void
    @State private var choosing = false

    var body: some View {
        GeometryReader { proxy in
            ScrollView {
                VStack(alignment: .leading, spacing: 18) {
                    if choosing {
                        if model.busy { PreparationProgress(model: model) }
                        else if let error = model.error {
                            NotebookEmpty(symbol: "wifi.slash", title: ui("The model is not ready"),
                                          subtitle: ui("Check the connection and try again. The network is only needed to download the model."))
                            Text(error).font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
                            NotebookButton(ui("Try again")) { model.prepare() }
                            NotebookButton(ui("Later"), tone: .secondary, action: done)
                        } else {
                            Text(ui("Choose a model")).font(PlexType.sans(34, .bold, relativeTo: .largeTitle))
                            Text(ui("It turns voice into text. It downloads once, then works offline."))
                                .font(PlexType.sans(17)).foregroundStyle(Palette.inkMuted)
                            EngineChoices(model: model)
                            Text(ui("You can change it or add the other one at any time.")).foregroundStyle(Palette.inkMuted)
                            Spacer(minLength: 18)
                            if model.setup == nil { NotebookButton(ui("Download %@", model.engine.title)) { model.prepare() } }
                            else { NotebookButton(ui("Done"), action: done) }
                            NotebookButton(ui("Later"), tone: .secondary, action: done)
                        }
                    } else {
                        Image("AmicoMark").resizable().scaledToFit().frame(width: 94, height: 94).accessibilityHidden(true)
                        Text(ui("Record, transcribe, read back.")).font(PlexType.sans(40, .bold, relativeTo: .largeTitle)).tracking(-0.75)
                            .accessibilityAddTraits(.isHeader)
                        Text(ui(UIDevice.current.userInterfaceIdiom == .pad ? "Everything happens on this iPad. Your voice is never sent to a server." : "Everything happens on this iPhone. Your voice is never sent to a server."))
                            .font(PlexType.sans(19)).foregroundStyle(Palette.inkMuted)
                        Spacer(minLength: 26)
                        VStack(alignment: .leading, spacing: 0) {
                            welcomeRow(ui("Audio and text stay here"), symbol: "lock")
                            NotebookRule()
                            welcomeRow(ui("Works offline too"), symbol: "wifi.slash")
                            NotebookRule()
                            welcomeRow(ui("No account"), symbol: "checkmark")
                        }.padding(.horizontal, 16).background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
                        if allowsSetup { NotebookButton(ui("Start")) { choosing = true } }
                        else { NotebookButton(ui("Done"), action: done) }
                    }
                }
                .frame(minHeight: max(0, proxy.size.height - (choosing ? 22 : 48)), alignment: .topLeading)
                .padding(.top, choosing ? 22 : 48).padding(.horizontal, 8).notebookColumn()
            }
        }.notebookPage()
    }

    private func welcomeRow(_ name: String, symbol: String) -> some View {
        Label {
            Text(name).font(PlexType.sans(17, .medium))
        } icon: { Image(systemName: symbol).foregroundStyle(Palette.brand) }
            .frame(minHeight: 52)
    }
}

struct NotebookDiagnostics: View {
    @Bindable var model: Workstation
    @State private var share: NotebookShareFile?
    @State private var error: String?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                measurements
                Toggle(ui("Word timings. In new transcriptions"), isOn: $model.includeWords)
                    .font(PlexType.sans(17)).padding(16).background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
                    .disabled(model.busy)
                NotebookButton(ui("Export measurements"), icon: "square.and.arrow.up") {
                    do { share = try .make(model.exportBenchmark(), extension: "json", label: "benchmark") }
                    catch { self.error = error.localizedDescription }
                }.disabled(model.busy || model.job?.attempts.isEmpty != false)
                Text(ui("JSON file, without audio or text")).font(PlexType.sans(14)).foregroundStyle(Palette.inkMuted)
                if let error { Text(error).foregroundStyle(Palette.danger) }
            }.padding(.vertical, 16).notebookColumn()
        }
        .notebookPage().notebookBar(ui("Diagnostics"))
        .sheet(item: $share) { NotebookActivity(file: $0) }
    }

    private var measurements: some View {
        let job = model.job
        let attempt = job?.attempts.last
        let health = attempt?.health
        let setup = job?.modelPreparation ?? model.setup?.timing
        let highest = [health?.peakFootprintBytes, attempt?.warmLoadPeakFootprintBytes].compactMap { $0 }.max()
        let rows: [(String, String?)] = [
            ("Audio length", job.map { clockText($0.duration) }),
            ("Download time", seconds(setup?.downloadSeconds)),
            ("First load", seconds(setup?.firstLoadSeconds)),
            ("Warm model load", seconds(attempt?.warmLoadSeconds)),
            ("Transcription time", job.map { seconds($0.processingSeconds) } ?? nil),
            ("Speed (RTF)", job?.rtf.map { $0.formatted(.number.precision(.fractionLength(3))) + "×" }),
            ("Wall time", seconds(health?.wallSeconds)),
            ("Peak memory", highest.map { ByteCountFormatter.string(fromByteCount: Int64($0), countStyle: .memory) }),
            ("Highest thermal state", health?.highestThermal.mapThermal),
            ("Battery", battery(health)),
        ]
        return VStack(spacing: 0) {
            ForEach(rows.indices, id: \.self) { i in
                LabeledContent(ui(rows[i].0), value: rows[i].1 ?? ui("Unavailable"))
                    .font(PlexType.sans(16)).padding(.vertical, 12)
                if i < rows.count - 1 { NotebookRule() }
            }
        }.padding(.horizontal, 16).background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
    }

    private func seconds(_ value: Double?) -> String? { value.map { $0.formatted(.number.precision(.fractionLength(2))) + " s" } }
    private func battery(_ health: RunHealth?) -> String? {
        guard let start = health?.initialBatteryPercent, let end = health?.finalBatteryPercent else { return nil }
        return "\(Int(start))% → \(Int(end))%"
    }
}

private extension String {
    var mapThermal: String { ui(capitalized) }
}
