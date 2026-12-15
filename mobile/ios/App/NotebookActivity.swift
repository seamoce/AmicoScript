import Foundation
import SwiftUI
import UIKit

struct NotebookShareFile: Identifiable {
    let id = UUID()
    let url: URL

    static func make(_ data: Data, extension ext: String, label: String) throws -> Self {
        let folder = FileManager.default.temporaryDirectory.appending(path: "amicoscript-export-\(UUID().uuidString)")
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: false)
        let url = folder.appending(path: label).appendingPathExtension(ext)
        do { try data.write(to: url, options: .atomic) }
        catch { try? FileManager.default.removeItem(at: folder); throw error }
        return NotebookShareFile(url: url)
    }

    func remove() { try? FileManager.default.removeItem(at: url.deletingLastPathComponent()) }
}

struct NotebookActivity: UIViewControllerRepresentable {
    let file: NotebookShareFile

    func makeUIViewController(context: Context) -> UIActivityViewController {
        let controller = UIActivityViewController(activityItems: [file.url], applicationActivities: nil)
        controller.completionWithItemsHandler = { _, _, _, _ in file.remove() }
        return controller
    }

    func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
