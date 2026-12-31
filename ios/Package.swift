// swift-tools-version: 5.9
import PackageDescription
let package = Package(
    name: "CallGuardRules",
    platforms: [.iOS(.v17), .macOS(.v13)],
    products: [.library(name: "RuleCore", targets: ["RuleCore"])],
    targets: [.target(name: "RuleCore"), .testTarget(name: "RuleCoreTests", dependencies: ["RuleCore"])]
)
