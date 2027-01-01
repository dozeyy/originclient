"""Test the shared motion and player-list column maths (gui/Motion, hud/TabColumns).

    python tools/motion-tests/run.py

Same result at 30, 60, 240 and 1000 FPS, positions on real screen pixels, and a player list that never
runs off the screen. Every module that carries either file carries shared/'s copy. CI: build-check.
"""
import glob
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
BASE = "src/*/java/com/origin/client/client/"
FILES = ("gui/Motion.java", "hud/TabColumns.java")


def main():
    bad = 0
    sources = []
    for rel in FILES:
        shared = os.path.join(ROOT, "src/mods/shared", BASE.replace("*", "client"), rel)
        sources.append(shared)
        want = open(shared, "rb").read().replace(b"\r\n", b"\n")
        for copy in glob.glob(os.path.join(ROOT, "src/mods/versions/*", BASE, rel)):
            if open(copy, "rb").read().replace(b"\r\n", b"\n") != want:
                print(f"FAIL {os.path.relpath(copy, ROOT)} differs from shared")
                bad += 1
    out = tempfile.mkdtemp(prefix="motion-")
    if subprocess.run(["javac", "--release", "8", "-d", out, *sources, os.path.join(HERE, "MotionTests.java")]).returncode:
        sys.exit("compile failed")
    bad += subprocess.run(["java", "-cp", out, "MotionTests"]).returncode
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
