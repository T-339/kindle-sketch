"""Collects the finished APK, the Windows program and all source into dist/."""

import os
import shutil
import subprocess
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
DIST = os.path.join(ROOT, "dist")
TOP = "Sketchbook and Drawing Bridge/"

os.makedirs(DIST, exist_ok=True)
apk = os.path.join(DIST, "Sketchbook.apk")
shutil.copy(os.path.join(ROOT, "android/app/build/outputs/apk/release/app-release.apk"), apk)
# Only files under version control, so the signing key can never slip in.
files = subprocess.run(["git", "ls-files", "-z"], cwd=ROOT, check=True,
                       capture_output=True).stdout.decode().split("\0")
with zipfile.ZipFile(os.path.join(DIST, "Sketchbook-and-Drawing-Bridge.zip"), "w",
                     zipfile.ZIP_DEFLATED) as z:
    z.write(apk, TOP + "Sketchbook.apk")
    for name in filter(None, files):
        z.write(os.path.join(ROOT, name), TOP + name)
print("\n".join(sorted(os.listdir(DIST))))
