// swift-tools-version: 5.9
import PackageDescription

// Libra 1.4: the comic, OPDS and Suwayomi parts that came from Asabunko by Stiven Gjekaj (GPL-3.0-or-later).
// The LNReader, Aidoku and Paperback loaders of Asabunko are not here: Libra uses legal sources only.
let package = Package(
    name: "LibraCore",
    platforms: [.iOS(.v17), .macOS(.v14)],
    products: [.library(name: "LibraCore", targets: ["LibraCore"])],
    targets: [
        // libarchive is in the SDK of iOS, with no headers. shim.h declares the functions that Libra uses.
        .systemLibrary(name: "CArchive", path: "Sources/CArchive"),
        .target(name: "LibraCore", dependencies: ["CArchive"]),
    ]
)
