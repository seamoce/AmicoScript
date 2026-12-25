import Foundation
import UniformTypeIdentifiers

/// Files are published by the share extension and consumed by the app. A directory move
/// exposes a complete copy; the source app's temporary URL never crosses the boundary.
struct SharedAudioInbox: Sendable {
    struct Entry: Identifiable, Sendable {
        let id: UUID
        let audioURL: URL
        var name: String { audioURL.lastPathComponent }
    }

    enum InboxError: Error { case noContainer, notAudio }

    let directory: URL
    private static let audioExtensions: Set<String> = ["aac", "aif", "aiff", "caf", "flac", "m4a", "mp3", "oga", "ogg", "opus", "wav", "wave"]
    private static let oggIdentifiers: Set<String> = ["org.xiph.ogg", "org.xiph.ogg-audio", "org.xiph.opus", "org.xiph.opus-audio"]

    static var pickerTypes: [UTType] {
        [.audio] + ["opus", "ogg", "oga"].compactMap { UTType(filenameExtension: $0) }
    }

    static func canLoadType(_ identifier: String) -> Bool {
        isAudioType(identifier) ||
            identifier == UTType.fileURL.identifier || identifier == UTType.data.identifier || identifier.hasPrefix("dyn.")
    }

    static func canLoadBytes(_ identifier: String, suggestedName: String?) -> Bool {
        let ext = (suggestedName as NSString?)?.pathExtension.lowercased() ?? ""
        return isAudioType(identifier) || audioExtensions.contains(ext)
    }

    private static func isAudioType(_ identifier: String) -> Bool {
        oggIdentifiers.contains(identifier) || UTType(identifier)?.conforms(to: .audio) == true
    }

    static func open() throws -> Self {
        guard let id = Bundle.main.object(forInfoDictionaryKey: "AmicoShareAppGroup") as? String,
              let group = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: id) else { throw InboxError.noContainer }
        return Self(directory: group.appending(path: "AudioInbox", directoryHint: .isDirectory))
    }

    func pending() throws -> [Entry] {
        let fm = FileManager.default
        guard fm.fileExists(atPath: directory.path) else { return [] }
        return try fm.contentsOfDirectory(at: directory, includingPropertiesForKeys: [.creationDateKey], options: .skipsHiddenFiles)
            .sorted { creationDate($0) < creationDate($1) }.compactMap { folder in
                guard let id = UUID(uuidString: folder.lastPathComponent),
                      let audio = try? fm.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.isRegularFileKey]).first,
                      (try? audio.resourceValues(forKeys: [.isRegularFileKey]).isRegularFile) == true else { return nil }
                return Entry(id: id, audioURL: audio)
            }
    }

    func enqueue(_ source: URL, suggestedName: String?, typeIdentifier: String) throws {
        guard source.isFileURL else { throw InboxError.notAudio }
        let scoped = source.startAccessingSecurityScopedResource()
        defer { if scoped { source.stopAccessingSecurityScopedResource() } }
        let values = try source.resourceValues(forKeys: [.isRegularFileKey, .isSymbolicLinkKey])
        guard values.isRegularFile == true, values.isSymbolicLink != true else { throw InboxError.notAudio }
        let name = try Self.filename(source: source, suggestedName: suggestedName, typeIdentifier: typeIdentifier)
        let fm = FileManager.default
        try fm.createDirectory(at: directory, withIntermediateDirectories: true)
        var root = directory
        var privacy = URLResourceValues()
        privacy.isExcludedFromBackup = true
        try root.setResourceValues(privacy)

        let id = UUID().uuidString
        let staged = directory.appending(path: ".\(id)", directoryHint: .isDirectory)
        try fm.createDirectory(at: staged, withIntermediateDirectories: false)
        defer { try? fm.removeItem(at: staged) }
        try fm.copyItem(at: source, to: staged.appending(path: name))
        try fm.moveItem(at: staged, to: directory.appending(path: id, directoryHint: .isDirectory))
    }

    func enqueue(_ data: Data, suggestedName: String?, typeIdentifier: String) throws {
        // Normally the provider supplies a file. Limit the staging size for providers that hand us bytes instead.
        guard !data.isEmpty, data.count <= 16 * 1024 * 1024 else { throw InboxError.notAudio }
        let temporary = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: temporary) }
        try data.write(to: temporary, options: .atomic)
        try enqueue(temporary, suggestedName: suggestedName, typeIdentifier: typeIdentifier)
    }

    func remove(_ entry: Entry) throws {
        try FileManager.default.removeItem(at: directory.appending(path: entry.id.uuidString, directoryHint: .isDirectory))
    }

    private func creationDate(_ url: URL) -> Date {
        (try? url.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? .distantPast
    }

    private static func filename(source: URL, suggestedName: String?, typeIdentifier: String) throws -> String {
        let proposed = (suggestedName as NSString?)?.lastPathComponent.trimmingCharacters(in: .whitespacesAndNewlines)
        let suffix = (proposed as NSString?)?.pathExtension.lowercased() ?? ""
        let sourceSuffix = source.pathExtension.lowercased()
        let ext: String
        if audioExtensions.contains(suffix) { ext = suffix }
        else if audioExtensions.contains(sourceSuffix) { ext = sourceSuffix }
        else if let typed = UTType(typeIdentifier), typed.conforms(to: .audio), let suggested = typed.preferredFilenameExtension,
                audioExtensions.contains(suggested) { ext = suggested }
        else {
            // Some providers expose Opus as an unnamed generic file. Read only the header.
            let file = try FileHandle(forReadingFrom: source)
            defer { try? file.close() }
            guard let header = try file.read(upToCount: 128), header.starts(with: Data("OggS".utf8)),
                  header.range(of: Data("OpusHead".utf8)) != nil else { throw InboxError.notAudio }
            ext = "opus"
        }
        let candidate = proposed.flatMap { $0.isEmpty ? nil : $0 } ?? source.lastPathComponent
        let basename = (candidate as NSString).pathExtension.isEmpty ? candidate : (candidate as NSString).deletingPathExtension
        let separators = CharacterSet.controlCharacters.union(CharacterSet(charactersIn: "/\\:"))
        let stem = basename.components(separatedBy: separators).joined(separator: " ")
            .trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: ".")))
        // Bound by bytes, not grapheme count, and never publish a hidden file.
        var safe = ""
        for character in stem where safe.utf8.count + String(character).utf8.count <= 180 { safe.append(character) }
        return "\(safe.isEmpty ? "Audio" : safe).\(ext)"
    }
}
