"""Build website/assets/mod-icons.svg: one <symbol> per mod-menu icon.

The source is the same v3 SVG pack the in-game mod menu is baked from
(tools/mod-menu/generate_icons.py), so the site and the game show the same
glyph for each mod. Re-run after the pack changes:

    python -I tools/website/build_mod_icons.py

site.js names each mod's symbol (MOD_ICONS); every id it uses must exist here.
"""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]
PACK = ROOT / "design" / "icon-proposals" / "origin-icon-system-v3" / "svg"
OUT = ROOT / "website" / "assets" / "mod-icons.svg"
# Menu chrome and title-screen glyphs are not mods; title-multiplayer stays (Friends & Party uses it).
SKIP = {"backing", "general", "hud-editor", "performance", "search", "origin-mark"}


def main() -> None:
    # Some glyphs build on Feather icons (MIT), so the sprite carries Feather's licence.
    lic = (PACK.parent / "LICENSE-Feather.txt").read_text(encoding="utf-8").replace("--", "-").strip()
    parts = ['<svg xmlns="http://www.w3.org/2000/svg">', "<!-- Origin mod icons. Some build on Feather icons:\n" + lic + "\n-->"]
    for path in sorted(PACK.glob("*.svg")):
        stem = path.stem
        if stem in SKIP or (stem.startswith("title-") and stem != "title-multiplayer"):
            continue
        text = path.read_text(encoding="utf-8")
        inner = text[text.index(">", text.index("<svg")) + 1: text.rindex("</svg>")].strip()
        inner = re.sub(r">\s+<", "><", inner)
        if re.search(r"<script|on\w+=|href=", inner, re.I):   # the pack is plain shapes; refuse anything else
            raise SystemExit(f"{path.name}: unexpected markup")
        parts.append(f'<symbol id="{stem}" viewBox="0 0 24 24"><g fill="none" stroke="currentColor" '
                     f'stroke-linecap="round" stroke-linejoin="round">{inner}</g></symbol>')
    parts.append("</svg>\n")
    OUT.write_text("".join(parts), encoding="utf-8", newline="\n")
    print(f"{OUT.relative_to(ROOT)}: {len(parts) - 3} icons, {OUT.stat().st_size} bytes")


if __name__ == "__main__":
    main()
