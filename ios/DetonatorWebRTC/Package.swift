// swift-tools-version: 5.10
// The swift-tools-version declares the minimum version of Swift required to build this package.

import PackageDescription

let package = Package(
    name: "DetonatorWebRTC",
    platforms: [
        .iOS(.v13),
    ],
    products: [
        // Products define the executables and libraries a package produces, making them visible to other packages.
        .library(
            name: "DetonatorWebRTC",
            targets: ["DetonatorWebRTC"]),
    ],
    dependencies: [
        .package(name: "Detonator", path: "../../../../../node_modules/detonator/ios/Detonator"),
        .package(url: "https://github.com/stasel/WebRTC.git", .upToNextMajor(from: "130.0.0"))
    ],
    targets: [
        // Targets are the basic building blocks of a package, defining a module or a test suite.
        // Targets can depend on other targets in this package and products from dependencies.
        .target(
            name: "DetonatorWebRTC",
            dependencies: [
                "Detonator",
                .product(name: "WebRTC", package: "WebRTC"),
            ]),

    ]
)
