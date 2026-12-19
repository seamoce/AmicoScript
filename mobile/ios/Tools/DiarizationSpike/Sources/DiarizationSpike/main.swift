import CoreML
import Foundation

// Usage: DiarizationSpike --models DIR [--cpu] [--speakers N] [--suffix S] AUDIO.wav [AUDIO.wav ...]
// Reads AUDIO.transcript.json next to each file when present; writes AUDIO.diarization.json.
var arguments = Array(CommandLine.arguments.dropFirst())
var models = URL(filePath: NSHomeDirectory()).appending(path: ".cache/amico-diarization-models")
var units: MLComputeUnits = .all
var inputs: [URL] = []
var speakers: Int?
var suffix = ""
while let argument = arguments.first {
    arguments.removeFirst()
    switch argument {
    case "--models": models = URL(filePath: arguments.removeFirst())
    case "--cpu": units = .cpuOnly
    case "--speakers": speakers = Int(arguments.removeFirst())
    case "--suffix": suffix = arguments.removeFirst()
    default: inputs.append(URL(filePath: argument))
    }
}
var length = 0
sysctlbyname("machdep.cpu.brand_string", nil, &length, nil, 0)
var brand = [CChar](repeating: 0, count: length)
sysctlbyname("machdep.cpu.brand_string", &brand, &length, nil, 0)
let hardware = String(cString: brand)
for audio in inputs {
    let stem = audio.deletingPathExtension()
    let transcript = URL(filePath: stem.path + ".transcript.json")
    let output = URL(filePath: stem.path + suffix + ".diarization.json")
    let report = try await DiarizationSpike.run(
        audio: audio, transcript: FileManager.default.fileExists(atPath: transcript.path) ? transcript : nil,
        output: output, models: models, computeUnits: units, speakers: speakers, hardware: hardware, simulator: false)
    print(String(format: "%@: %d speakers, cold %.2f s, warm %.2f s, diarize %.2f s (RTF %.4f), peak %.0f MB",
                 audio.lastPathComponent, report.speakers.count, report.coldPrepareSeconds, report.warmLoadSeconds,
                 report.diarizeWallSeconds, report.realTimeFactor, Double(report.peakFootprintBytes) / 1_048_576))
}
