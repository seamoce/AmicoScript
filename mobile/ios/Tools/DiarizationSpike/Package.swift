// swift-tools-version: 6.0
// Mac runner for the debug-only diarization spike in App/DiarizationSpike.swift (symlinked, same code as the phone).
import PackageDescription

let package = Package(
    name: "DiarizationSpike",
    platforms: [.macOS(.v15)],
    dependencies: [.package(url: "https://github.com/FluidInference/FluidAudio.git", exact: "0.18.7")],
    targets: [
        .executableTarget(
            name: "DiarizationSpike",
            dependencies: [.product(name: "FluidAudio", package: "FluidAudio")],
            swiftSettings: [.define("DIARIZATION_SPIKE"), .swiftLanguageMode(.v5)]
        ),
    ]
)
