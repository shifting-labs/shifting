"""Run the helper's pure pairing lifecycle and input tests without an app, Keychain, or CloudKit."""

import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile


apple = Path(__file__).resolve().parents[1]
with tempfile.TemporaryDirectory(prefix="shifting-helper-pairing-") as directory:
    package = Path(directory)
    source = package / "Sources/HelperPairing"
    tests = package / "Tests/HelperPairingTests"
    source.mkdir(parents=True)
    tests.mkdir(parents=True)
    for name in ["HelperPairingSession", "HelperInput", "HelperProtocol", "HelperSources"]:
        shutil.copyfile(apple / f"ShiftingMacHelper/{name}.swift", source / f"{name}.swift")
    for name in ["HelperPairingSessionTests", "HelperInputTests"]:
        shutil.copyfile(apple / f"ShiftingMacHelperTests/{name}.swift", tests / f"{name}.swift")
    dependency = json.dumps(str(apple / "Packages/ShiftingSync"))
    (package / "Package.swift").write_text('''// swift-tools-version: 6.0
import PackageDescription
let package = Package(name: "HelperPairing", platforms: [.macOS(.v14)],
  dependencies: [.package(path: ''' + dependency + ''')],
  targets: [
    .target(name: "HelperPairing", dependencies: [.product(name: "ShiftingSync", package: "ShiftingSync")]),
    .testTarget(name: "HelperPairingTests", dependencies: ["HelperPairing", .product(name: "ShiftingSync", package: "ShiftingSync")]),
  ])
''')
    subprocess.run(["swift", "test", "--package-path", str(package), *sys.argv[1:]], check=True)
