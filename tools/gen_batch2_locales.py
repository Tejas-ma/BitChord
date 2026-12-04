#!/usr/bin/env python3
"""Generate Batch 2 locale catalogues.

Each new locale gets:

  app/src/main/res/values-<qualifier>/strings.xml   full key parity with values/strings.xml
  desktopApp/src/main/resources/strings/<tag>.xml    the app catalogue desktop reads
  desktopApp/src/main/resources/strings/desktop-<tag>.xml  the desktop-only catalogue

The catalogues are seeded from the English source, exactly as the Batch 1
Indian catalogues were: every key is present so nothing falls back mid-screen,
and native copy can replace the values without touching the keys. Re-running
is a no-op for locales that already exist.
"""

from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
DESKTOP = ROOT / "desktopApp/src/main/resources/strings"

# Batch 2 tags, minus the ones the tree already ships.
NEW_TAGS = [
    "fil", "af", "am", "ar", "az", "be", "bg", "bs", "ca", "cs", "da", "el",
    "en-GB", "en-IN", "es-419", "es-US", "et", "eu", "fa", "fi", "fr-CA",
    "gl", "hr", "hu", "hy", "is", "ka", "kk", "km", "ky", "lo", "lt", "lv",
    "mk", "mn", "ms", "my", "nb", "nl", "pt-BR", "pt-PT", "ro", "si", "sk",
    "sl", "sq", "sr", "sw", "uk", "uz", "zu",
]

HEADER = """    <!--
        Batch 2 locale. Every key from values/strings.xml is present so nothing
        falls back to English mid-screen; the values are the English source,
        ready for a native translator to replace. Format placeholders (%1$s,
        %2$d) and escaped apostrophes (\\') must survive verbatim.
    -->
"""


def qualifier(tag: str) -> str:
    if tag == "zh-CN":
        return "zh"
    if tag == "zh-TW":
        return "zh-rTW"
    if "-" in tag:
        lang, region = tag.split("-", 1)
        if region.isdigit():
            return f"b+{lang}+{region}"
        return f"{lang}-r{region}"
    return tag


def with_header(xml: str) -> str:
    return re.sub(r"<resources>\n", "<resources>\n" + HEADER, xml, count=1)


def main() -> int:
    base = (RES / "values/strings.xml").read_text(encoding="utf-8")
    desktop_app = (DESKTOP / "en.xml").read_text(encoding="utf-8")
    desktop_only = (DESKTOP / "desktop-en.xml").read_text(encoding="utf-8")

    created = []
    for tag in NEW_TAGS:
        q = qualifier(tag)
        android_dir = RES / f"values-{q}"
        android_file = android_dir / "strings.xml"
        if not android_file.exists():
            android_dir.mkdir(parents=True, exist_ok=True)
            android_file.write_text(with_header(base), encoding="utf-8")
            created.append(str(android_file.relative_to(ROOT)))

        app_file = DESKTOP / f"{tag}.xml"
        if not app_file.exists():
            app_file.write_text(with_header(desktop_app), encoding="utf-8")
            created.append(str(app_file.relative_to(ROOT)))

        only_file = DESKTOP / f"desktop-{tag}.xml"
        if not only_file.exists():
            only_file.write_text(with_header(desktop_only), encoding="utf-8")
            created.append(str(only_file.relative_to(ROOT)))

    print(f"created {len(created)} file(s) for {len(NEW_TAGS)} locales")
    for line in created:
        print("  " + line)
    return 0


if __name__ == "__main__":
    sys.exit(main())
