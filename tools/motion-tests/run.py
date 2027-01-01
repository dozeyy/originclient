"""Test the motion, player-list column and Motion Blur maths (gui/Motion, hud/TabColumns, mods/BlurTrail).

    python tools/motion-tests/run.py

Same result at 30, 60, 240 and 1000 FPS, positions on real screen pixels, and a player list that never
runs off the screen. Every module that carries a file carries the same copy (BlurTrail lives only in the
versions whose blur runs through post chains, so 1.21.11's is the reference; each of those also needs the
baked 60 FPS chains and the shader step the test assumes). CI: build-check.
"""
import glob
import json
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
BASE = "src/*/java/com/origin/client/client/"
FILES = {"gui/Motion.java": "shared", "hud/TabColumns.java": "shared", "mods/BlurTrail.java": "versions/1.21.11"}
SHADER_STEP = "max(abs(gap) * (1.0 - keep), vec3(1.0 / 255.0))"


def blur_assets():
    """Failures in the blur modules' assets, and the baked Blend of each notch."""
    bad, baked = 0, None
    for java in sorted(glob.glob(os.path.join(ROOT, "src/mods/versions/*", BASE, "mods/BlurTrail.java"))):
        module = java.split("/src/client/")[0] if "/src/client/" in java else java.split(os.sep + "src" + os.sep + "client")[0]
        assets = os.path.join(module, "src/client/resources/assets/originclient")
        if SHADER_STEP not in open(os.path.join(assets, "shaders/post/motion_blur.fsh"), encoding="utf-8").read():
            print(f"FAIL {os.path.basename(module)}: motion_blur.fsh lost its smallest step")
            bad += 1
        values = []
        for notch in range(1, 11):
            chain = json.load(open(os.path.join(assets, f"post_effect/motion_blur_{notch}.json"), encoding="utf-8"))
            uniforms = chain["passes"][0]["uniforms"]
            uniform = (uniforms["BlendConfig"] if isinstance(uniforms, dict) else uniforms)[0]
            value = uniform.get("value", uniform.get("values"))
            values.append(value[0] if isinstance(value, list) else value)
        if baked is not None and values != baked:
            print(f"FAIL {os.path.basename(module)}: baked chains {values} differ from {baked}")
            bad += 1
        baked = baked or values
    return bad, baked


def main():
    bad = 0
    sources = []
    for rel, home in FILES.items():
        shared = os.path.join(ROOT, "src/mods", home, BASE.replace("*", "client"), rel)
        sources.append(shared)
        want = open(shared, "rb").read().replace(b"\r\n", b"\n")
        for copy in glob.glob(os.path.join(ROOT, "src/mods/versions/*", BASE, rel)):
            if open(copy, "rb").read().replace(b"\r\n", b"\n") != want:
                print(f"FAIL {os.path.relpath(copy, ROOT)} differs from {home}")
                bad += 1
    out = tempfile.mkdtemp(prefix="motion-")
    if subprocess.run(["javac", "--release", "8", "-d", out, *sources, os.path.join(HERE, "MotionTests.java")]).returncode:
        sys.exit("compile failed")
    asset_bad, baked = blur_assets()
    bad += asset_bad
    bad += subprocess.run(["java", "-cp", out, "MotionTests", *map(str, baked)]).returncode
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main()
