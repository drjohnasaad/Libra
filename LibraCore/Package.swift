// swift-tools-version: 6.0
import PackageDescription

// Libra 1.4: the comic, OPDS and Suwayomi parts that came from Asabunko by Stiven Gjekaj (GPL-3.0-or-later).
// Libra 1.5: Asabunko's plugin loaders (LNReader JavaScript plugins, Aidoku WebAssembly sources, Paperback 0.9
// extensions), behind Libra's legal-sources guard (Plugins/PluginGuard.swift). iOS 18, because WasmKit needs it.
let package = Package(
    name: "LibraCore",
    platforms: [.iOS(.v18), .macOS(.v15)],
    products: [.library(name: "LibraCore", targets: ["LibraCore"])],
    dependencies: [
        // A WebAssembly interpreter in Swift, for the sources of Aidoku. Apache License 2.0.
        .package(url: "https://github.com/swiftwasm/WasmKit", exact: "0.4.2"),
        // An HTML parser with CSS selectors, as jsoup, for the html functions of Aidoku and Paperback. MIT License.
        .package(url: "https://github.com/scinfu/SwiftSoup", exact: "2.14.3"),
    ],
    targets: [
        // libarchive is in the SDK of iOS, with no headers. shim.h declares the functions that Libra uses.
        .systemLibrary(name: "CArchive", path: "Sources/CArchive"),
        .target(
            name: "LibraCore",
            dependencies: ["CArchive", .product(name: "WasmKit", package: "WasmKit"), .product(name: "SwiftSoup", package: "SwiftSoup")],
            resources: [.copy("Resources/libraries.js"), .copy("Resources/host.js"), .copy("Resources/lnreader.js"), .copy("Resources/paperback.js")]
        ),
    ],
    // The Libra code here was written for the Swift 5 language mode.
    swiftLanguageModes: [.v5]
)
