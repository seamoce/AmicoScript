// swift-tools-version: 6.0
import PackageDescription

let package = Package(
    name: "AmicoCore",
    platforms: [.iOS(.v18), .macOS(.v15)],
    products: [.library(name: "AmicoCore", targets: ["AmicoCore"])],
    dependencies: [.package(url: "https://github.com/groue/GRDB.swift.git", exact: "7.12.1")],
    targets: [
        .target(name: "AmicoCore", dependencies: [.product(name: "GRDB", package: "GRDB.swift")]),
        .testTarget(name: "AmicoCoreTests", dependencies: ["AmicoCore"]),
    ]
)
