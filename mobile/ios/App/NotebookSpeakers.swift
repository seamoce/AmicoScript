import AmicoCore
import SwiftUI

func voiceName(_ name: String?, _ number: Int) -> String {
    name.map { $0.isEmpty ? ui("Me") : $0 } ?? ui("Voice %lld", number)
}

extension SpeakerLabels {
    func displayName(_ voice: String) -> String { voiceName(names[voice], (voices.firstIndex(of: voice) ?? 0) + 1) }
}

struct PeopleChips: View {
    @Binding var people: [String]
    @State private var adding = false
    @State private var name = ""

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Label(ui("People present"), systemImage: "person.2")
                .font(PlexType.sans(17, .medium))
            ChipFlow {
                Text(ui("Me")).modifier(VoiceChip(person: true))
                ForEach(people, id: \.self) { person in
                    Button { people.removeAll { $0 == person } } label: {
                        Label(person, systemImage: "xmark").modifier(VoiceChip(person: true))
                    }.buttonStyle(.plain).accessibilityLabel(ui("Remove %@", person))
                }
                Button { name = ""; adding = true } label: {
                    Label(ui("Add"), systemImage: "plus").modifier(VoiceChip(action: true))
                }.buttonStyle(.plain)
            }
            Text(ui("These help name the voices after transcription."))
                .font(PlexType.sans(13, relativeTo: .footnote)).foregroundStyle(Palette.inkMuted)
        }.frame(maxWidth: .infinity, alignment: .leading).padding(14)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
            .alert(ui("Add a name"), isPresented: $adding) {
                TextField(ui("Name"), text: $name)
                Button(ui("Cancel"), role: .cancel) {}
                Button(ui("Add")) {
                    let candidate = cleanPerson(name)
                    if !candidate.isEmpty && candidate != ui("Me") && !people.contains(candidate) { people.append(candidate) }
                }
            }
    }
}

private func cleanPerson(_ raw: String) -> String {
    String(raw.split(whereSeparator: \.isWhitespace).joined(separator: " ").prefix(80))
}

private struct VoiceChip: ViewModifier {
    var selected = false
    var person = false
    var action = false
    func body(content: Content) -> some View {
        content.font(PlexType.sans(15, .medium, relativeTo: .subheadline)).lineLimit(1)
            .foregroundStyle(selected ? .white : action ? Palette.brand : Palette.ink)
            .padding(.horizontal, 12).padding(.vertical, 7)
            .background(selected ? Palette.brandFill : person ? Palette.brandMuted : action ? .clear : Palette.surfaceAlt, in: Capsule())
            .overlay { if action { Capsule().strokeBorder(Palette.border, lineWidth: 1) } }
            .frame(minHeight: 44).contentShape(Rectangle())
            .accessibilityAddTraits(selected ? .isSelected : [])
    }
}

private struct ChipFlow: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let (_, size) = arrangement(proposal.width ?? .infinity, subviews)
        return size
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let (frames, _) = arrangement(bounds.width, subviews)
        for (view, frame) in zip(subviews, frames) {
            view.place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), anchor: .topLeading,
                       proposal: ProposedViewSize(frame.size))
        }
    }

    private func arrangement(_ width: CGFloat, _ subviews: Subviews) -> ([CGRect], CGSize) {
        var x = 0.0, y = 0.0, rowHeight = 0.0, maxX = 0.0
        let frames = subviews.map { view in
            let ideal = view.sizeThatFits(.unspecified)
            let size = view.sizeThatFits(ProposedViewSize(width: min(width, ideal.width), height: nil))
            if x > 0 && x + size.width > width { x = 0; y += rowHeight; rowHeight = 0 }
            let rect = CGRect(origin: CGPoint(x: x, y: y), size: size)
            maxX = max(maxX, rect.maxX); rowHeight = max(rowHeight, size.height); x = rect.maxX + 8
            return rect
        }
        return (frames, CGSize(width: maxX, height: y + rowHeight))
    }
}

struct SpeakerReview: View {
    let model: Workstation
    let playback: RecordingPlayback
    @State var draft: SpeakerLabels
    @State private var custom: String?
    @State private var name = ""
    @State private var playing: String?
    @State private var error: String?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NotebookDrawer(title: ui("Who’s speaking?"), detent: .fraction(0.84)) {
            Text(ui("This iPhone separated %lld voices. Listen to a sample of each and pick a name.", draft.voices.count))
                .foregroundStyle(Palette.inkMuted)
            ForEach(draft.voices, id: \.self) { card($0) }
            if draft.voices.count > 1 { mergeControl }
            Text(ui("Voices are an estimate and are less reliable when people talk over each other. Wrong line? Press and hold it and choose another voice."))
                .font(PlexType.sans(13, relativeTo: .footnote)).foregroundStyle(Palette.inkMuted)
            if let error { Text(error).foregroundStyle(Palette.danger) }
        }
        .safeAreaInset(edge: .bottom, spacing: 0) {
            NotebookButton(ui("Use these names")) {
                do { draft.confirmed = true; try model.saveSpeakers(draft); dismiss() }
                catch { self.error = error.localizedDescription }
            }
            .frame(maxWidth: Metrics.maximumContentWidth).padding(.horizontal, 20).padding(.vertical, 10)
            .background(Palette.canvas)
        }
        .alert(ui("Other name"), isPresented: Binding(get: { custom != nil }, set: { if !$0 { custom = nil } })) {
            TextField(ui("Name"), text: $name)
            Button(ui("Cancel"), role: .cancel) { custom = nil }
            Button(ui("Save")) {
                let candidate = cleanPerson(name)
                if let custom, !candidate.isEmpty { draft.name(custom, as: candidate == ui("Me") ? "" : candidate) }
                custom = nil
            }
        }
        .onAppear { playback.pause() }
        .onDisappear { playback.pause() }
        .onChange(of: playback.isPlaying) { _, value in if !value { playing = nil } }
    }

    private func card(_ voice: String) -> some View {
        let number = (draft.voices.firstIndex(of: voice) ?? 0) + 1
        let sample = draft.sample(voice)
        let selected = draft.names[voice]
        let people = [""] + (model.clip.flatMap { model.people(for: $0.id) } ?? [])
        let options = people + (selected.flatMap { people.contains($0) ? nil : [$0] } ?? [])
        return VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 12) {
                NotebookIcon(symbol: playing == voice ? "pause.fill" : "play.fill", title: ui(playing == voice ? "Pause" : "Play sample"), color: Palette.brand) {
                    if playing == voice { playback.pause(); playing = nil }
                    else if let sample {
                        playback.pause()
                        playing = voice
                        playback.play(from: sample.start, through: sample.end) { self.error = $0.localizedDescription }
                    }
                }.background(Palette.brandMuted, in: Circle()).disabled(sample == nil)
                VStack(alignment: .leading, spacing: 2) {
                    Text(ui("Voice %lld · %lld%% of the time", number, draft.percent(voice))).font(PlexType.sans(15, .bold))
                    if let sample, let quote = draft.quote(for: sample, lines: model.segments) {
                        Text(ui("“%@”", quote)).font(PlexType.sans(15)).lineLimit(1).foregroundStyle(Palette.inkMuted)
                    } else if sample == nil {
                        Text(ui("No clear sample")).font(PlexType.sans(15)).foregroundStyle(Palette.inkMuted)
                    }
                }
            }
            ChipFlow {
                ForEach(options, id: \.self) { person in
                    Button { draft.name(voice, as: person) } label: {
                        HStack(spacing: 5) {
                            if selected == person { Image(systemName: "checkmark") }
                            Text(voiceName(person, number))
                        }.modifier(VoiceChip(selected: selected == person))
                    }.buttonStyle(.plain)
                }
                Button { name = selected ?? ""; custom = voice } label: {
                    Text(ui("Other name")).modifier(VoiceChip())
                }.buttonStyle(.plain)
            }
        }.frame(maxWidth: .infinity, alignment: .leading).padding(14)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
    }

    private var mergeControl: some View {
        Menu {
            ForEach(draft.voices, id: \.self) { source in
                Menu(draft.displayName(source)) {
                    ForEach(draft.voices.filter { $0 != source }, id: \.self) { target in
                        Button(ui("Merge into %@", draft.displayName(target))) {
                            playback.pause(); draft.merge(source, into: target)
                        }
                    }
                }
            }
        } label: {
            Label(ui("Same person: merge"), systemImage: "arrow.triangle.merge")
                .font(PlexType.sans(16, .medium)).frame(maxWidth: .infinity, minHeight: 52, alignment: .leading)
                .padding(.horizontal, 14).background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
        }
    }
}

struct SpeakerModelCard: View {
    let model: Workstation
    @State private var removing = false

    var body: some View {
        let size = ByteCountFormatter.string(fromByteCount: Int64(SpeakerModel.bytes), countStyle: .file)
        VStack(alignment: .leading, spacing: 10) {
            Text(ui("Speaker labels")).font(PlexType.sans(17, .bold))
            Text(ui("Optional · %@ · Separates voices on this device", size)).foregroundStyle(Palette.inkMuted)
            switch model.phase {
            case let .speakerDownload(value):
                ProgressView(value: value) { Text(value.formatted(.percent.precision(.fractionLength(0)))) }
                NotebookButton(ui("Cancel"), tone: .secondary) { model.stop() }
            case .speakerProbe:
                ProgressView(ui("Testing the model on this device"))
                NotebookButton(ui("Cancel"), tone: .secondary) { model.stop() }
            default:
                if model.speakerReady {
                    Text(ui("Ready offline")).foregroundStyle(Palette.good)
                    NotebookButton(ui("Remove model"), icon: "trash", tone: .secondary) { removing = true }.disabled(model.busy)
                } else {
                    NotebookButton(ui("Download speaker model"), icon: "arrow.down.circle") { model.prepareSpeakers() }.disabled(model.busy || !model.available)
                }
            }
        }.frame(maxWidth: .infinity, alignment: .leading).padding(16)
            .background(Palette.surface, in: RoundedRectangle(cornerRadius: 16))
            .confirmationDialog(ui("Remove speaker model?"), isPresented: $removing, titleVisibility: .visible) {
                Button(ui("Remove model"), role: .destructive) { model.removeSpeakers() }
            } message: { Text(ui("Existing speaker labels are kept.")) }
    }
}
