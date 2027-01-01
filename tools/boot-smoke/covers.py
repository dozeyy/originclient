#!/usr/bin/env python3
"""Prepare a boot of a COVERED Minecraft version, the way players run it (CI only, boot-smoke covers mode).

Why: one module jar serves several Minecraft versions (live-modules.json "versions": 1.21.4 serves 1.21.2,
1.21.3 and 1.21.4). boot-smoke's normal mode runs the module's own runClient, i.e. its source compiled for its
PRIMARY version (gradle.properties minecraft_version) with that version's Sodium + Iris. A covered version was
never booted: different Minecraft, different Fabric API, different Sodium/Iris from the launcher catalog.

What players actually run on a covered version is:
    the covering module's BUILT jar  +  that Minecraft version  +  Fabric API (newest release for it,
    FabricApiInstaller)  +  every mod PerformanceModCatalog lists for it (Sodium, Iris, Lithium, ...)
So this builds exactly that, production-style: a tiny Loom project with NO sources of its own
(<out>/build.gradle) that runs the covered Minecraft version with fabric.addMods=<out>/mods, and <out>/mods
holds the production jars. Fabric Loader remaps intermediary jars to the dev namespace at launch (the same
path a jar dropped into run/mods takes), so the built Origin jar's own refmap is what applies -- not a dev
recompile. 26.x is unobfuscated: nothing is remapped at all.

The project copies the covering module's Gradle wrapper, settings.gradle, plugins block, mappings line and
loader pin, so it runs on the same Gradle + Loom as the module. tools/boot-smoke/smoke.py then boots <out>
like any module (same READY marker, same failure patterns, --perf, --companions, --run-java); name the out
folder after the Minecraft version so smoke.py's catalog lookups (--companions) use the covered version's row.

1.16.5 and 1.17.1 boot through the prodClient task instead (PRODUCTION below): the real production game, intermediary
names and no runtime remapping, which is the launch players get. Their mods do not survive the dev-namespace remap:
Lithium 0.7.5 (1.17.1) has a class with both getSize() and method_12197(), which the Mojang names merge into one, so
Fabric Loader's RuntimeModRemapper stops with "Unfixable conflicts" before the title (run 53093690729).

Every download is checked: catalog jars against the catalog's own SHA-512 (what the launcher checks), Fabric
API against Modrinth's SHA-512; only https://cdn.modrinth.com is accepted.

--pair <pairId> (U5.2b configurations): boot the same set with Sodium + Iris swapped for an older pair the launcher
may pin per profile (ManagedPins.Data.cs AlternatePins, the launcher's own SHA-512 pins), exactly as the launcher's
LaunchSwap does: the catalog's sodium-fabric-* / iris-fabric-* jars are replaced by the pair's. It writes
<out>/pair-expect.txt so smoke.py --expect-perf can require the mod list to name THAT pair (on 1.21.1 the Origin jar
also nests the shipped pair; the top-level one must win). A pairId starting "probe-" comes from probe-pairs.txt: a
CI-only pair outside the module's compat gates (Origin must switch those hooks off and still reach the title).

--player <sodium>/<iris> (the player's own mods win, PlayerOverrides.cs): boot the set the launcher builds for a
PROFILE that holds the player's own Sodium + Iris (Modrinth version numbers; iris "-" = the player has no Iris).
Origin's top-level Sodium/Iris jars are left out of the launch (matched by the mod id in each jar, not its name), the
player's jars go in beside Origin's; Origin's jar may still nest its own pair (1.21.1), and Fabric Loader takes the
player's top-level copy over a nested one. With no player Iris and an Origin jar that nests Iris, the boot runs with
-Dfabric.debug.disableModIds=iris, exactly what the launcher adds (shaders off for that profile). Writes
pair-expect.txt with the versions the jars declare (iris=absent when it must NOT load).

Usage: covers.py <module-dir> <mc-version> --out <dir> [--pair <pairId> | --player <sodium>/<iris>]
Exit 0 = project ready, 1 = a check failed (printed as ::error), 2 = usage.
"""
import argparse
import glob
import hashlib
import json
import os
import re
import shutil
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
CATALOG = os.path.join(ROOT, "src", "OriginLauncher.App", "Core", "Loaders", "PerformanceModCatalog.Data.cs")
PINS = os.path.join(ROOT, "src", "OriginLauncher.App", "Core", "Loaders", "ManagedPins.Data.cs")
# CI-only Sodium + Iris pairs OUTSIDE a module's compat-gates ranges (pairId "probe-..."): a green boot proves the
# gates switch those features off cleanly. Same row shape as ManagedPins; the launcher never reads this file.
PROBES = os.path.join(ROOT, "tools", "boot-smoke", "probe-pairs.txt")
# ["<mc>:<sodium|iris>-<pairId>"] = new("<version>", "<url>", "<file>", "<sha512>")
ALT_PIN = re.compile(r'\["([^"]+):(sodium|iris)-([^"]+)"\] = new\("[^"]*", "([^"]+)", "([^"/\\]+\.jar)", "([0-9a-fA-F]{128})"\)')
# What the launcher's LaunchSwap replaces (ConfigurationCatalog.ReplacedPrefixes).
REPLACED = ("sodium-fabric-", "iris-fabric-")
LIVE = os.path.join(ROOT, "src", "mods", "live-modules.json")
API = "https://api.modrinth.com/v2"
UA = "originclient-ci/1.0 (github.com/dozeyy/originclient)"
HOST = "cdn.modrinth.com"
# new PerfMod("<version>", "<url>", "<file>", "<sha512>") -- the SHA is optional in the record, required here.
PERF_MOD = re.compile(r'new PerfMod\("[^"]*", "([^"]+)", "([^"/\\]+\.jar)"(?:, "([0-9a-fA-F]{128})")?\)')
# Minecraft versions whose catalog mods only run under intermediary names: boot them with Loom's production task.
PRODUCTION = ("1.16.5", "1.17.1")
SAFE_FILE = re.compile(r"^[A-Za-z0-9._+\-]+\.jar$")


class CoverError(Exception):
    pass


def covering_module(live_json_text, mc_version):
    """The live module whose 'versions' list holds mc_version, or None."""
    for m in json.loads(live_json_text)["modules"]:
        if mc_version in m.get("versions", []):
            return m["module"]
    return None


def catalog_mods(catalog_text, mc_version):
    """[(url, file, sha512)] for every mod the launcher catalog installs on mc_version. Raises when the entry is
    missing, a jar has no SHA-512 pin, or Sodium / Iris is absent (the boot would prove nothing about shaders)."""
    start = catalog_text.find('["%s"] = new(' % mc_version)
    if start < 0:
        raise CoverError(f"PerformanceModCatalog has no entry for {mc_version}")
    end = catalog_text.find("\n", start)
    out = []
    for url, fn, sha in PERF_MOD.findall(catalog_text[start:end if end >= 0 else len(catalog_text)]):
        if not sha:
            raise CoverError(f"{mc_version}: catalog jar {fn} has no SHA-512 pin")
        out.append((url, fn, sha.lower()))
    names = [fn.lower() for _u, fn, _s in out]
    for need in ("sodium", "iris"):
        if not any(n.startswith(need) for n in names):
            raise CoverError(f"{mc_version}: catalog entry has no {need} jar")
    return out


def alternate_pair(pins_text, mc_version, pair):
    """[(url, file, sha512)] of the pair's Sodium + Iris pins for mc_version. Raises unless both are pinned."""
    got = {fam: (url, fn, sha.lower()) for mc, fam, pid, url, fn, sha in ALT_PIN.findall(pins_text)
           if mc == mc_version and pid == pair}
    missing = [f for f in ("sodium", "iris") if f not in got]
    if missing:
        raise CoverError(f"{mc_version}: ManagedPins has no {'/'.join(missing)} pin for pair {pair}")
    return [got["sodium"], got["iris"]]


def swap_pair(mods, alternates):
    """The catalog set with its sodium-fabric-* / iris-fabric-* jars replaced by the pair (LaunchSwap's rule)."""
    kept = [m for m in mods if not m[1].lower().startswith(REPLACED)]
    if len(mods) - len(kept) != 2:
        raise CoverError(f"expected exactly one sodium-fabric and one iris-fabric catalog jar, replaced {len(mods) - len(kept)}")
    return kept + list(alternates)


def mod_identity(jar_path):
    """(id, version) from a jar's fabric.mod.json, or (None, None)."""
    import zipfile
    try:
        with zipfile.ZipFile(jar_path) as z:
            meta = json.loads(z.read("fabric.mod.json").decode("utf-8", "replace"), strict=False)
        return meta.get("id"), meta.get("version")
    except (KeyError, OSError, ValueError, zipfile.BadZipFile):
        return None, None


def nests(jar_path, mod_id):
    """True when the jar nests a jar whose fabric.mod.json id is mod_id (META-INF/jars/*)."""
    import io
    import zipfile
    with zipfile.ZipFile(jar_path) as z:
        for name in z.namelist():
            if name.startswith("META-INF/jars/") and name.endswith(".jar"):
                try:
                    with zipfile.ZipFile(io.BytesIO(z.read(name))) as inner:
                        if json.loads(inner.read("fabric.mod.json").decode("utf-8", "replace"), strict=False).get("id") == mod_id:
                            return True
                except (KeyError, ValueError, zipfile.BadZipFile):
                    continue
    return False


def player_version(slug, version_number, mc_version, fetch_json=None):
    """(url, filename, sha512) of one exact Modrinth version of slug for mc_version (the player's own copy)."""
    fetch_json = fetch_json or (lambda u: json.loads(_get(u)))
    q = "game_versions=" + urllib.parse.quote(json.dumps([mc_version])) + "&loaders=" + urllib.parse.quote('["fabric"]')
    v = next((x for x in fetch_json(f"{API}/project/{slug}/version?{q}") if x.get("version_number") == version_number), None)
    if not v:
        raise CoverError(f"Modrinth lists no {slug} {version_number} for {mc_version}")
    f = next((x for x in v.get("files", []) if x.get("primary")), None) or (v.get("files") or [None])[0]
    if not f or not f.get("hashes", {}).get("sha512"):
        raise CoverError(f"{slug} {version_number} has no file with a SHA-512")
    return f["url"], f["filename"], f["hashes"]["sha512"].lower()


def parse_player(spec):
    """'<sodium>/<iris>' -> (sodium, iris or None). iris '-' = the player has no Iris."""
    sodium, sep, iris = spec.partition("/")
    if not sep or not sodium or not iris or not re.fullmatch(r"[0-9A-Za-z.+_-]+", sodium + iris):
        raise CoverError(f"--player: expected <sodium>/<iris> Modrinth version numbers, got {spec!r}")
    return sodium, (None if iris == "-" else iris)


def jar_version(filename):
    """'sodium-fabric-0.6.5+mc1.21.1.jar' -> 'sodium', '0.6.5+mc1.21.1'."""
    base = filename[:-4] if filename.lower().endswith(".jar") else filename
    for prefix in REPLACED:
        if base.lower().startswith(prefix):
            return prefix.split("-")[0], base[len(prefix):]
    raise CoverError(f"not a Sodium/Iris jar name: {filename}")


def gradle_property(props_text, key):
    m = re.search(r"^\s*%s\s*=\s*(\S+)\s*$" % re.escape(key), props_text, re.M)
    return m.group(1) if m else None


def _strip_comments(gradle_text):
    return re.sub(r"/\*.*?\*/|//[^\n]*", "", gradle_text, flags=re.S)


def build_gradle(module_gradle_text, disable_ids=None, production=False):
    """The cover project's build.gradle, derived from the covering module's: same plugins block, same mappings
    line (none on unobfuscated 26.x), same configuration for fabric-loader. No sources, no Origin dependency:
    every mod (Origin included) comes in through fabric.addMods as a production jar."""
    code = _strip_comments(module_gradle_text)
    m = re.search(r"^plugins\s*\{.*?^\}", code, re.S | re.M)
    if not m:
        raise CoverError("covering module's build.gradle has no plugins { } block")
    plugins = m.group(0)
    mappings = "\tmappings loom.officialMojangMappings()\n" if re.search(r"^\s*mappings\s+loom\.officialMojangMappings\(\)", code, re.M) else ""
    if not mappings and re.search(r"^\s*mappings\s", code, re.M):
        raise CoverError("covering module uses a mappings line other than officialMojangMappings(); not handled")
    cfg = re.search(r'^\s*(modImplementation|implementation)\s+"net\.fabricmc:fabric-loader:', code, re.M)
    if not cfg:
        raise CoverError("covering module's build.gradle declares no fabric-loader dependency")
    return (
        "// GENERATED by tools/boot-smoke/covers.py (CI only): boots a covered Minecraft version with the\n"
        "// covering module's BUILT jar + the launcher catalog's mods, all loaded from mods/ (fabric.addMods).\n"
        f"{plugins}\n\n"
        "repositories {\n\tmavenCentral()\n}\n\n"
        "dependencies {\n"
        '\tminecraft "com.mojang:minecraft:${project.minecraft_version}"\n'
        f"{mappings}"
        f'\t{cfg.group(1)} "net.fabricmc:fabric-loader:${{project.loader_version}}"\n'
        "}\n\n"
        "loom {\n\truns {\n\t\tclient {\n"
        '\t\t\tproperty "fabric.addMods", file("mods").absolutePath\n'
        + (f'\t\t\tproperty "fabric.debug.disableModIds", "{",".join(disable_ids)}"\n' if disable_ids else "")
        + "\t\t}\n\t}\n}\n"
        + (_prod_client(disable_ids) if production else "")
    )


def _prod_client(disable_ids=None):
    """The prodClient task: vanilla's obfuscated jar + Fabric Loader + intermediary, mods/ as they ship.
    setFrom, not from: Loom's default adds this project's own (empty) jar as a mod. java.library.path: these
    versions keep their LWJGL natives in separate jars that a launcher extracts first. smoke.py already runs
    inside xvfb-run."""
    return (
        '\ntasks.register("prodClient", net.fabricmc.loom.task.prod.ClientProductionRunTask) {\n'
        '\tmods.setFrom(fileTree("mods") { include "*.jar" })\n'
        '\trunDir = file("run")\n'
        "\tuseXVFB = false\n"
        "\tjvmArgs.add('-Dfabric.debug.loadLate=indium')\n"
        '\tdef natives = tasks.named("extractNatives")\n'
        "\tdependsOn natives\n"
        '\tjvmArgs.add(natives.map { "-Djava.library.path=" + it.destinationDir.absolutePath })\n'
        + (f'\tjvmArgs.add("-Dfabric.debug.disableModIds={",".join(disable_ids)}")\n' if disable_ids else "")
        + "}\n"
    )


def gradle_properties(module_props_text, mc_version, run_java=0):
    """The module's gradle.properties with minecraft_version swapped for the covered version.

    run_java = the Java major players' game runs on, when it is older than Gradle's JVM (1.20.x: 17). Loom
    otherwise sees Gradle's Java 21 and swaps the game's LWJGL 3.3.1 for 3.3.2 (LWJGL3UpgradeLibraryProcessor:
    "Java 19+ and the version's LWJGL does not support it"), which players never get and which Sodium 0.5's
    early LWJGL check refuses ("currently active LWJGL version is not compatible", boot-smoke 40245168662).
    fabric.loom.runtimeJavaCompatibilityVersion tells Loom the real runtime, so the vanilla LWJGL stays."""
    if gradle_property(module_props_text, "minecraft_version") is None:
        raise CoverError("covering module's gradle.properties has no minecraft_version")
    out = re.sub(r"^(\s*minecraft_version\s*=\s*)\S+", lambda m: m.group(1) + mc_version, module_props_text, flags=re.M)
    if run_java:
        out = out.rstrip("\n") + f"\nfabric.loom.runtimeJavaCompatibilityVersion={int(run_java)}\n"
    return out


def built_jar(module_dir):
    """The module's release jar in build/libs (not -sources / -dev). Exactly one, or raise."""
    jars = [j for j in glob.glob(os.path.join(module_dir, "build", "libs", "*.jar"))
            if not re.search(r"-(sources|dev|javadoc)\.jar$", j)]
    if len(jars) != 1:
        raise CoverError(f"expected exactly one built jar in {module_dir}/build/libs, found {[os.path.basename(j) for j in jars]}"
                         " (run `gradlew build` in the module first)")
    return jars[0]


def pick_newest_release(versions):
    """FabricApiInstaller's rule (ModrinthReleasePicker): version_type == release, newest date_published."""
    rel = [v for v in versions if v.get("version_type") == "release"]
    return max(rel, key=lambda v: v.get("date_published", "")) if rel else None


def _get(url, tries=4):
    last = None
    for i in range(tries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=90) as r:
                return r.read()
        except urllib.error.HTTPError as e:
            if e.code == 404:
                raise CoverError(f"404 {url}")
            last = e
        except (urllib.error.URLError, TimeoutError, ConnectionError) as e:
            last = e
        time.sleep(5 * (i + 1))
    raise CoverError(f"{url}: {last}")


def _download(url, filename, sha512, out_dir, fetch=_get):
    parts = urllib.parse.urlsplit(url)
    if parts.scheme != "https" or parts.hostname != HOST:
        raise CoverError(f"refusing {url}: only https://{HOST}")
    if not SAFE_FILE.match(filename):
        raise CoverError(f"unsafe jar name {filename!r}")
    data = fetch(url)
    got = hashlib.sha512(data).hexdigest()
    if got != (sha512 or "").lower():
        raise CoverError(f"{filename}: sha512 {got[:16]}... != pinned {(sha512 or '')[:16]}...")
    with open(os.path.join(out_dir, filename), "wb") as f:
        f.write(data)


def fabric_api(mc_version, fetch_json=None):
    """(url, filename, sha512, version_number) of the Fabric API release a fresh install of mc_version gets now."""
    fetch_json = fetch_json or (lambda u: json.loads(_get(u)))
    q = "game_versions=" + urllib.parse.quote(json.dumps([mc_version])) + "&loaders=" + urllib.parse.quote('["fabric"]')
    v = pick_newest_release(fetch_json(f"{API}/project/fabric-api/version?{q}"))
    if not v:
        raise CoverError(f"Modrinth lists no Fabric API release for {mc_version}")
    f = next((x for x in v.get("files", []) if x.get("primary")), None) or (v.get("files") or [None])[0]
    if not f:
        raise CoverError(f"Fabric API {v.get('version_number')} has no file")
    return f["url"], f["filename"], f.get("hashes", {}).get("sha512", ""), v.get("version_number", "?")


def prepare(module_dir, mc_version, out, run_java=0, pair=None, player=None):
    module_dir = os.path.abspath(module_dir)
    name = os.path.basename(module_dir)
    with open(LIVE, encoding="utf-8") as f:
        owner = covering_module(f.read(), mc_version)
    if owner != name:
        raise CoverError(f"{mc_version} is covered by module {owner!r}, not {name!r} (live-modules.json)")
    with open(CATALOG, encoding="utf-8") as f:
        mods = catalog_mods(f.read(), mc_version)
    alternates = None
    if pair:
        with open(PINS, encoding="utf-8") as f:
            pins = f.read()
        # Plus CI-only probe pairs the compat gates must refuse (never offered to players).
        with open(PROBES, encoding="utf-8") as f:
            pins += "\n" + f.read()
        alternates = alternate_pair(pins, mc_version, pair)
        mods = swap_pair(mods, alternates)
    if pair and player:
        raise CoverError("--pair and --player are different launches; pick one")
    jar = built_jar(module_dir)
    disable = []
    if player and player[1] is None and nests(jar, "iris"):
        disable = ["iris"]   # the launcher's PlayerOverrides keeps Origin's nested Iris out of the launch

    if os.path.exists(out):
        shutil.rmtree(out)
    os.makedirs(os.path.join(out, "mods"))
    # The launcher makes config/ before every launch (VersionManager.cs); FerriteCore crashes the boot without it.
    os.makedirs(os.path.join(out, "run", "config"))
    # Same Gradle (wrapper), plugin repositories and Loom as the covering module.
    shutil.copytree(os.path.join(module_dir, "gradle"), os.path.join(out, "gradle"))
    for fn in ("gradlew", "gradlew.bat", "settings.gradle"):
        if os.path.exists(os.path.join(module_dir, fn)):
            shutil.copy2(os.path.join(module_dir, fn), os.path.join(out, fn))
    os.chmod(os.path.join(out, "gradlew"), 0o755)
    with open(os.path.join(module_dir, "gradle.properties"), encoding="utf-8") as f:
        props = gradle_properties(f.read(), mc_version, run_java)
    with open(os.path.join(out, "gradle.properties"), "w", encoding="utf-8", newline="\n") as f:
        f.write(props)
    with open(os.path.join(module_dir, "build.gradle"), encoding="utf-8") as f:
        gradle = build_gradle(f.read(), disable, mc_version in PRODUCTION)
    with open(os.path.join(out, "build.gradle"), "w", encoding="utf-8", newline="\n") as f:
        f.write(gradle)

    loaded = []
    shutil.copy2(jar, os.path.join(out, "mods", os.path.basename(jar)))
    loaded.append(f"{os.path.basename(jar)} (built from src/mods/versions/{name})")
    for url, fn, sha in mods:
        _download(url, fn, sha, os.path.join(out, "mods"))
        loaded.append(f"{fn} (catalog, sha512 ok)")
    url, fn, sha, ver = fabric_api(mc_version)
    _download(url, fn, sha, os.path.join(out, "mods"))
    loaded.append(f"{fn} (Fabric API {ver}, newest release, sha512 ok)")
    if player:
        # Origin leaves its own top-level Sodium/Iris out of this profile's launch (by mod id, like the launcher).
        for fn in sorted(os.listdir(os.path.join(out, "mods"))):
            path = os.path.join(out, "mods", fn)
            if fn != os.path.basename(jar) and mod_identity(path)[0] in ("sodium", "iris"):
                os.remove(path)
                loaded.append(f"{fn}: Origin's copy left out (the player's own wins)")
        expect = {"iris": "absent"}
        for slug, vn in (("sodium", player[0]), ("iris", player[1])):
            if vn is None:
                continue
            url, fn, sha = player_version(slug, vn, mc_version)
            _download(url, fn, sha, os.path.join(out, "mods"))
            mid, mver = mod_identity(os.path.join(out, "mods", fn))
            if mid != slug or not mver:
                raise CoverError(f"{fn}: fabric.mod.json says id {mid!r}, expected {slug}")
            expect[slug] = mver
            loaded.append(f"{fn} (the player's own {slug} {mver}, sha512 ok)")
        if disable:
            loaded.append("-Dfabric.debug.disableModIds=" + ",".join(disable) + " (Origin's nested Iris kept out)")
        with open(os.path.join(out, "pair-expect.txt"), "w", encoding="ascii", newline="\n") as f:
            for k in ("sodium", "iris"):
                f.write(f"{k}={expect[k]}\n")
    if alternates:
        with open(os.path.join(out, "pair-expect.txt"), "w", encoding="ascii", newline="\n") as f:
            for _url, fn, _sha in alternates:
                fam, v = jar_version(fn)
                f.write(f"{fam}={v}\n")
        loaded.append(f"pair {pair}: {', '.join(fn for _u, fn, _s in alternates)} replace the catalog's Sodium + Iris")
    return loaded


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("module")
    ap.add_argument("mc_version")
    ap.add_argument("--out", required=True)
    ap.add_argument("--run-java", type=int, default=0, help="the game JVM players use, when older than Gradle's (keeps vanilla LWJGL)")
    ap.add_argument("--pair", default="", help="swap in this vetted older Sodium + Iris pair (ManagedPins AlternatePins), e.g. 0.6.5+1.8.1")
    ap.add_argument("--player", default="", help="a profile with the player's own <sodium>/<iris> (Modrinth version numbers; iris '-' = none)")
    a = ap.parse_args()
    if not os.path.isfile(os.path.join(a.module, "build.gradle")):
        print(f"covers: no build.gradle in {a.module}", file=sys.stderr)
        return 2
    try:
        loaded = prepare(a.module, a.mc_version, os.path.abspath(a.out), a.run_java, a.pair or None,
                         parse_player(a.player) if a.player else None)
    except (CoverError, OSError) as e:
        print(f"::error title=covers {a.mc_version}::{e}")
        return 1
    print(f"covers: {a.mc_version} via module {os.path.basename(os.path.abspath(a.module))}: project at {a.out}, mods/:")
    for l in loaded:
        print(f"covers:   {l}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
