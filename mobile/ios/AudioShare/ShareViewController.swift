import SwiftUI
import UIKit
import UniformTypeIdentifiers

final class ShareViewController: UIViewController {
    override func viewDidLoad() {
        super.viewDidLoad()
        let providers = (extensionContext?.inputItems as? [NSExtensionItem] ?? []).flatMap { $0.attachments ?? [] }
        let hosted = UIHostingController(rootView: ShareAudioScreen(providers: providers) { [weak self] in
            self?.extensionContext?.completeRequest(returningItems: nil)
        })
        addChild(hosted)
        hosted.view.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(hosted.view)
        NSLayoutConstraint.activate([
            hosted.view.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            hosted.view.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            hosted.view.topAnchor.constraint(equalTo: view.topAnchor),
            hosted.view.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])
        hosted.didMove(toParent: self)
    }
}

private struct ShareAudioScreen: View {
    let providers: [NSItemProvider]
    let done: () -> Void

    @State private var counts: (saved: Int, failed: Int)?

    var body: some View {
        VStack(spacing: 16) {
            Image(systemName: counts?.saved == 0 ? "waveform.slash" : "waveform")
                .font(.largeTitle).foregroundStyle(.tint).accessibilityHidden(true)
            if let counts {
                if counts.saved > 0 {
                    Text("Audio ready to import").font(.title2.bold())
                    Text("Open AmicoScript to find the audio in your local library.")
                    if counts.failed > 0 { Text("Some items were not audio files and were skipped.") }
                } else {
                    Text("Could not share audio").font(.title2.bold())
                    Text("Share an audio file or voice message from the other app, not a link or text.")
                }
                Button("Done", action: done).buttonStyle(.borderedProminent)
            } else {
                ProgressView("Copying audio on this iPhone…")
            }
        }
        .multilineTextAlignment(.center)
        .padding(24)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .task {
            guard counts == nil else { return }
            guard let inbox = try? SharedAudioInbox.open() else { counts = (0, providers.count); return }
            var saved = 0
            for provider in providers {
                if (try? await copy(provider, into: inbox)) != nil { saved += 1 }
            }
            counts = (saved, providers.count - saved)
        }
    }

    private func copy(_ provider: NSItemProvider, into inbox: SharedAudioInbox) async throws {
        let name = provider.suggestedName
        let ids = provider.registeredTypeIdentifiers.filter(SharedAudioInbox.canLoadType)
        // Prefer an audio representation over a generic file or opaque data representation.
        for id in ids.sorted(by: { rank($0) < rank($1) }) where id != UTType.fileURL.identifier {
            do {
                try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, any Error>) in
                    _ = provider.loadInPlaceFileRepresentation(forTypeIdentifier: id) { url, _, error in
                        do {
                            guard let url else { throw error ?? SharedAudioInbox.InboxError.notAudio }
                            // If the provider made a temporary copy, iOS can delete it when the callback returns.
                            try inbox.enqueue(url, suggestedName: name, typeIdentifier: id)
                            continuation.resume()
                        } catch { continuation.resume(throwing: error) }
                    }
                }
                return
            } catch { /* Try the provider's next file representation. */ }
        }
        if ids.contains(UTType.fileURL.identifier) {
            do {
                try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, any Error>) in
                    provider.loadItem(forTypeIdentifier: UTType.fileURL.identifier) { item, error in
                        do {
                            guard let url = (item as? URL) ?? (item as? Data).flatMap({ URL(dataRepresentation: $0, relativeTo: nil) })
                            else { throw error ?? SharedAudioInbox.InboxError.notAudio }
                            try inbox.enqueue(url, suggestedName: name, typeIdentifier: UTType.fileURL.identifier)
                            continuation.resume()
                        } catch { continuation.resume(throwing: error) }
                    }
                }
                return
            } catch { /* Some voice providers expose only bytes. */ }
        }
        guard let id = ids.first(where: { SharedAudioInbox.canLoadBytes($0, suggestedName: name) }) else {
            throw SharedAudioInbox.InboxError.notAudio
        }
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, any Error>) in
            _ = provider.loadDataRepresentation(forTypeIdentifier: id) { data, error in
                do {
                    guard let data else { throw error ?? SharedAudioInbox.InboxError.notAudio }
                    try inbox.enqueue(data, suggestedName: name, typeIdentifier: id)
                    continuation.resume()
                } catch { continuation.resume(throwing: error) }
            }
        }
    }

    private func rank(_ id: String) -> Int { id == UTType.data.identifier ? 1 : 0 }
}
