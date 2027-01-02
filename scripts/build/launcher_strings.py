"""Export, validate and pack the five-language launcher catalog without external dependencies."""
import argparse
import json
import lzma
from pathlib import Path
import re

CATALOG = Path(__file__).resolve().parents[2] / "android/app/src/main/assets/launcher-strings.xz"
LANGUAGES = ("en", "zh", "ru", "es", "pt")
FIELD = re.compile(r"\{\w+\}")


def unpack(data):
    if data["k"] != data["en"] or not data["k"]:
        raise ValueError("Expected nonempty English keys")
    count = len(data["k"])
    if any(len(data[lang]) != count for lang in LANGUAGES):
        raise ValueError("Mismatched locale counts")
    templates = set(data["templates"])
    if len(templates) != len(data["templates"]) or not templates.issubset(range(count)):
        raise ValueError("Invalid template indices")
    rows = []
    for index in range(count):
        row = {lang: data[lang][index] for lang in LANGUAGES}
        if index in templates:
            row["template"] = True
        rows.append(row)
    return rows


def pack(rows):
    if not rows:
        raise ValueError("Missing catalog entries")
    data = {"k": [], **{lang: [] for lang in LANGUAGES}, "templates": []}
    names = {}
    for index, row in enumerate(rows):
        key = row["en"]
        expected = sorted(FIELD.findall(key))
        for language in LANGUAGES:
            value = row[language]
            if not value.strip() or sorted(FIELD.findall(value)) != expected:
                raise ValueError(f"Invalid {language} translation or placeholders for {key!r}")
            data[language].append(value)
        for name in (key, row["zh"]):
            if names.setdefault(name, index) != index:
                raise ValueError(f"Ambiguous source or legacy alias {name!r}")
        if row.get("template"):
            if not expected:
                raise ValueError(f"Template has no arguments: {key!r}")
            data["templates"].append(index)
        data["k"].append(key)
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group()
    group.add_argument("--export", type=Path, metavar="JSON")
    group.add_argument("--pack", type=Path, metavar="JSON")
    args = parser.parse_args()
    if args.pack:
        data = pack(json.loads(args.pack.read_text(encoding="utf-8-sig")))
        payload = json.dumps(data, ensure_ascii=False, separators=(",", ":")).encode()
        temporary = CATALOG.with_suffix(".xz.tmp")
        temporary.write_bytes(lzma.compress(payload))
        temporary.replace(CATALOG)
    else:
        data = json.loads(lzma.decompress(CATALOG.read_bytes()))
        rows = unpack(data)
        if pack(rows) != data:
            raise ValueError("Catalog failed round-trip validation")
        if args.export:
            args.export.parent.mkdir(parents=True, exist_ok=True)
            args.export.write_text(json.dumps(rows, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Verified {len(data['k'])} English keys and {len(data['templates'])} runtime templates in five languages")


if __name__ == "__main__":
    main()
