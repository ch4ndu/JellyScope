#!/usr/bin/env python3
# SPDX-License-Identifier: MPL-2.0
"""Assign an app-specific build UUID before jpackage signs the macOS launcher."""

import plistlib
import subprocess
import sys
import tempfile
import uuid
import zipfile
from pathlib import Path


def launcher_uuid(path):
    lines = subprocess.check_output(["dwarfdump", "--uuid", path], text=True).splitlines()
    if len(lines) != 1 or not lines[0].startswith("UUID: "):
        sys.exit(f"Expected one Mach-O UUID in {path}")
    return uuid.UUID(lines[0].split()[1])


work = Path(__file__).resolve().parents[1]
bundle_id = (work / "bundle-id").read_text()
expected = work / "launcher-uuid"
if sys.argv[1] == "--verify":
    app = Path(sys.argv[2])
    info = plistlib.loads((app / "Contents/Info.plist").read_bytes())
    if info["CFBundleIdentifier"] != bundle_id or not info.get("NSLocalNetworkUsageDescription"):
        sys.exit("Unexpected macOS bundle identifier or missing local network description")
    actual = launcher_uuid(app / "Contents/MacOS" / info["CFBundleExecutable"])
    if actual != uuid.UUID(expected.read_text()):
        sys.exit(f"Unexpected packaged launcher UUID {actual}")
    subprocess.run(["codesign", "--verify", "--strict", app], check=True)
    print(f"Verified macOS launcher {bundle_id} {actual}")
    sys.exit(0)

jdk = Path((work / "jdk-home").read_text())
resource = "jdk/jpackage/internal/resources/jpackageapplauncher"
with tempfile.TemporaryDirectory(dir=work) as patch:
    launcher = Path(patch) / resource
    launcher.parent.mkdir(parents=True)
    with zipfile.ZipFile(jdk / "jmods/jdk.jpackage.jmod") as module:
        data = module.read("classes/" + resource)
    launcher.write_bytes(data)
    original = launcher_uuid(launcher)
    # LC_UUID and its 24-byte command size precede the UUID in the arm64 launcher.
    header = bytes.fromhex("1b000000 18000000")
    command = header + original.bytes
    if data.count(command) != 1:
        sys.exit("Expected one matching LC_UUID in the JDK launcher")
    unique = uuid.uuid5(original, bundle_id)
    launcher.write_bytes(data.replace(command, header + unique.bytes))
    expected.write_text(str(unique))
    subprocess.run([jdk / "bin/jpackage", f"-J--patch-module=jdk.jpackage={patch}", *sys.argv[1:]], check=True)
