import AmicoCore
import SwiftUI

struct NotebookAbout: View {
    private static let source = URL(string: "https://github.com/seamoce/AmicoScript")!
    private static let modelHub = URL(string: "https://huggingface.co")!

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                masthead
                NotebookSettingsGroup(title: ui("Project")) {
                    reference(ui("Website"), symbol: "globe", url: URL(string: "https://seamoce.github.io/AmicoScript/")!)
                    NotebookRule()
                    reference(ui("Documentation"), symbol: "book", url: URL(string: "https://seamoce.github.io/AmicoScript/docs.html")!)
                    NotebookRule()
                    reference(ui("Source code"), symbol: "chevron.left.forwardslash.chevron.right", url: Self.source)
                    NotebookRule()
                    reference(ui("Benchmarks"), symbol: "chart.bar", url: Self.source.appending(path: "blob/main/BENCHMARKS.md"))
                    NotebookRule()
                    reference(ui("Report an issue"), symbol: "exclamationmark.bubble", url: Self.source.appending(path: "issues"))
                    NotebookRule()
                    reference(ui("Telegram community"), symbol: "bubble.left.and.bubble.right", url: URL(string: "https://t.me/amicoscript")!)
                }
                NotebookSettingsGroup(title: ui("Transcription models")) {
                    modelReference(.whisper, credit: ui("OpenAI model · Argmax Core ML build"))
                    NotebookRule()
                    reference("OpenAI Whisper", symbol: "doc.text", detail: ui("Original model"),
                              url: Self.modelHub.appending(path: "openai/whisper-small"))
                    NotebookRule()
                    modelReference(.parakeet, credit: ui("NVIDIA model · FluidInference Core ML build"))
                    NotebookRule()
                    reference("NVIDIA Parakeet", symbol: "doc.text", detail: ui("Original model"),
                              url: Self.modelHub.appending(path: "nvidia/parakeet-tdt-0.6b-v3"))
                }
                NotebookSettingsGroup(title: ui("Acknowledgments")) {
                    reference("WhisperKit", symbol: "cpu", detail: "Argmax", url: URL(string: "https://github.com/argmaxinc/argmax-oss-swift")!)
                    NotebookRule()
                    reference("FluidAudio", symbol: "waveform", detail: "FluidInference", url: URL(string: "https://github.com/FluidInference/FluidAudio")!)
                    NotebookRule()
                    reference("GRDB.swift", symbol: "cylinder", detail: ui("Local library database"), url: URL(string: "https://github.com/groue/GRDB.swift")!)
                    NotebookRule()
                    reference("IBM Plex", symbol: "textformat", detail: "Plex Sans & Plex Mono", url: URL(string: "https://github.com/IBM/plex")!)
                    NotebookRule()
                    NavigationLink {
                        NotebookLicenses()
                    } label: {
                        NotebookSettingsRow(title: ui("Open-source licenses"), symbol: "doc.text")
                    }.buttonStyle(NotebookPress())
                }
            }.padding(.vertical, 16).notebookColumn()
        }
        .notebookPage().notebookBar(ui("About"))
    }

    private var masthead: some View {
        VStack(alignment: .leading, spacing: 8) {
            Image("AmicoMark").resizable().scaledToFit().frame(width: 64, height: 64).accessibilityHidden(true)
            Text("AmicoScript").font(PlexType.sans(34, .bold, relativeTo: .largeTitle)).tracking(-0.65)
                .accessibilityAddTraits(.isHeader)
            Text(version).font(PlexType.mono(14)).foregroundStyle(Palette.inkMuted)
            Text(ui("An open-source transcription app.")).font(PlexType.sans(17))
            Link(destination: URL(string: "https://github.com/seamoce")!) {
                Label("GitHub · @seamoce", systemImage: "arrow.up.right")
                    .font(PlexType.sans(17, .medium)).foregroundStyle(Palette.brand)
                    .frame(minHeight: Metrics.minimumTarget)
            }.buttonStyle(NotebookPress())
            Label(ui("Recordings and transcripts stay on this device unless you export them."), systemImage: "lock")
                .font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                .padding(.top, 4)
        }.frame(maxWidth: .infinity, alignment: .leading).padding(16)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: Metrics.cardRadius))
    }

    private var version: String {
        guard let version = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String else {
            return ui("Version unavailable")
        }
        if let build = Bundle.main.object(forInfoDictionaryKey: "CFBundleVersion") as? String {
            return ui("Version %@ · Build %@", version, build)
        }
        return ui("Version %@", version)
    }

    private func modelReference(_ engine: Engine, credit: String) -> some View {
        let spec = EngineSpec.forEngine(engine)
        let url = Self.modelHub.appending(path: spec.repository).appending(path: "tree").appending(path: spec.revision)
        return reference(engine.title, symbol: "waveform", detail: credit, url: url)
    }

    private func reference(_ title: String, symbol: String, detail: String? = nil, url: URL) -> some View {
        Link(destination: url) {
            NotebookSettingsRow(title: title, symbol: symbol, detail: detail, indicator: .external)
        }.buttonStyle(NotebookPress())
    }
}

private struct NotebookLicenses: View {
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 24) {
                NotebookSettingsGroup(title: ui("Project")) {
                    license("AmicoScript", file: "AmicoScript-LICENSE")
                }
                NotebookSettingsGroup(title: ui("Acknowledgments")) {
                    license("WhisperKit", file: "WhisperKit-LICENSE")
                    NotebookRule()
                    license(ui("WhisperKit notices"), file: "WhisperKit-NOTICES")
                    NotebookRule()
                    license("FluidAudio", file: "FluidAudio-LICENSE")
                    NotebookRule()
                    license(ui("Speaker model attribution"), file: "SpeakerModel-NOTICE")
                    NotebookRule()
                    license("CC BY 4.0", file: "CC-BY-4.0")
                    NotebookRule()
                    Link(destination: SpeakerModel.source.appending(path: "tree/\(SpeakerModel.revision)")) {
                        NotebookSettingsRow(title: ui("Speaker labels"), symbol: "person.2", indicator: .external)
                    }.buttonStyle(NotebookPress())
                    NotebookRule()
                    Link(destination: URL(string: "https://github.com/FluidInference/FluidAudio/tree/v0.18.7/ThirdPartyLicenses")!) {
                        NotebookSettingsRow(title: ui("FluidAudio third-party notices"), symbol: "doc.text", indicator: .external)
                    }.buttonStyle(NotebookPress())
                    NotebookRule()
                    license("GRDB.swift", file: "GRDB-LICENSE")
                    NotebookRule()
                    license("IBM Plex Sans", file: "OFL-IBMPlexSans")
                    NotebookRule()
                    license("IBM Plex Mono", file: "OFL-IBMPlexMono")
                }
            }.padding(.vertical, 16).notebookColumn()
        }
        .notebookPage().notebookBar(ui("Open-source licenses"))
    }

    private func license(_ title: String, file: String) -> some View {
        NavigationLink {
            NotebookLicenseText(title: title, file: file)
        } label: {
            NotebookSettingsRow(title: title, symbol: "doc.text")
        }.buttonStyle(NotebookPress())
    }
}

private struct NotebookLicenseText: View {
    let title: String
    let file: String

    var body: some View {
        ScrollView {
            Text(verbatim: text ?? ui("License text unavailable"))
                .font(PlexType.mono(14)).textSelection(.enabled)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.vertical, 16).notebookColumn()
        }
        .notebookPage().notebookBar(title)
    }

    private var text: String? {
        guard let url = Bundle.main.url(forResource: file, withExtension: "txt") else { return nil }
        return try? String(contentsOf: url, encoding: .utf8)
    }
}
