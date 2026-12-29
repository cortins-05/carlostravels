// swift-tools-version: 6.1
import PackageDescription

let package = Package(
    name: "Core",
    platforms: [.iOS(.v18), .macOS(.v15)],
    products: [
        .library(name: "CarlosCore", targets: ["CarlosCore"]),
        .library(name: "CarlosStore", targets: ["CarlosStore"]),
    ],
    dependencies: [
        .package(url: "https://github.com/groue/GRDB.swift.git", exact: "7.12.1"),
        // Only used on Linux, where CryptoKit does not exist.
        .package(url: "https://github.com/apple/swift-crypto.git", exact: "5.4.0"),
    ],
    targets: [
        .target(
            name: "CarlosCore",
            dependencies: [
                .product(name: "Crypto", package: "swift-crypto", condition: .when(platforms: [.linux]))
            ]),
        .target(
            name: "CarlosStore",
            dependencies: ["CarlosCore", .product(name: "GRDB", package: "GRDB.swift")]),
        .testTarget(name: "CarlosCoreTests", dependencies: ["CarlosCore"]),
        .testTarget(
            name: "CarlosStoreTests",
            dependencies: ["CarlosStore", "CarlosCore", .product(name: "GRDB", package: "GRDB.swift")]),
    ],
    swiftLanguageModes: [.v6]
)
