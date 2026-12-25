"""Cross-check of the Java reports with the original's own tools.

The Java program writes its workbooks and PDF reports of every recorded case into a folder
(``com.warehousecube.io.ExportsCrossCheck``, a class of the test sources). This script reads those
files with the tools of the original side - openpyxl for workbooks (``xlsx_describe``), the PDF
reader of ``pdf_describe`` for the reports - and compares what they find with what the same tools
found in the original's files when the reference was recorded
(``src/test/resources/golden/io/exports``).

    1. mvn -q -B -DbuildDirectory=target-exports test-compile
    2. java -cp <classes;test-classes;dependencies> com.warehousecube.io.ExportsCrossCheck <folder>
    3. python parity/check_io_exports_cross.py <folder>

A workbook must give the identical description: sheets, order, every cell with its type, value
and look, column widths, frozen panes, merged ranges. A PDF must have the same pages of the same
size, the same fonts, title and author, the same number of pictures on every page and the same
lines of text in the same order; the lines are compared as they stand and, where that differs,
without white space. A case the original could not write must not have a Java file either.

Where the reference keeps the original's PDF itself (``pdf/<case>.pdf``), the two files are also
compared in what they draw and where (``pdf_describe.drawing``): every line of text with its
position, font, size and colour, every filled rectangle, every ruled line and every picture, in
drawing order, to a thousandth of a point. That stands in for looking at rendered pages.

The exit code is 0 when nothing differs.
"""
from __future__ import annotations

import gzip
import json
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))

import pdf_describe  # noqa: E402
import xlsx_describe  # noqa: E402

GOLDEN = HERE.parent / "src" / "test" / "resources" / "golden" / "io" / "exports"


def load(path: Path):
    with gzip.open(path, "rb") as f:
        return json.loads(f.read().decode("utf-8"))


def plain(value):
    """Through JSON, as the reference was stored."""
    return json.loads(json.dumps(value))


def first_difference(a, b, where="$"):
    if type(a) is not type(b):
        return f"{where}: {a!r} != {b!r}"[:300]
    if isinstance(a, dict):
        if list(a) != list(b):
            return f"{where}: keys {list(a)} != {list(b)}"[:300]
        for k in a:
            d = first_difference(a[k], b[k], f"{where}.{k}")
            if d:
                return d
        return None
    if isinstance(a, list):
        if len(a) != len(b):
            return f"{where}: {len(a)} items != {len(b)} items"
        for i, (x, y) in enumerate(zip(a, b)):
            d = first_difference(x, y, f"{where}[{i}]")
            if d:
                return d
        return None
    return None if a == b else f"{where}: {a!r} != {b!r}"[:300]


def check_workbook(path: Path, recorded: dict, name: str, problems: list, counts: dict):
    if "sheets" not in recorded:
        counts["no file on either side"] += 0 if path.exists() else 1
        if path.exists():
            problems.append(f"{name}: the original writes no workbook ({recorded}), there is a Java file")
        return
    if not path.exists():
        problems.append(f"{name}: no Java workbook")
        return
    d = first_difference(recorded, plain(xlsx_describe.describe(path.read_bytes())))
    if d:
        problems.append(f"{name} workbook: {d}")
    else:
        counts["workbooks identical"] += 1
        counts["cells"] += sum(len(s["cells"]) for s in recorded["sheets"])


def check_pdf(path: Path, recorded: dict, name: str, problems: list, counts: dict):
    if "page_count" not in recorded:
        counts["no file on either side"] += 0 if path.exists() else 1
        if path.exists():
            problems.append(f"{name}: the original writes no PDF ({recorded}), there is a Java file")
        return
    if not path.exists():
        problems.append(f"{name}: no Java PDF")
        return
    mine = plain(pdf_describe.describe(path.read_bytes()))
    before = len(problems)
    for key in ("page_count", "fonts", "info"):
        if mine[key] != recorded[key]:
            problems.append(f"{name} PDF {key}: {recorded[key]!r} != {mine[key]!r}")
    exact = True
    for i, (a, b) in enumerate(zip(recorded["pages"], mine["pages"])):
        for key in ("size", "rotate", "images"):
            if a[key] != b[key]:
                problems.append(f"{name} PDF page {i + 1} {key}: {a[key]!r} != {b[key]!r}")
        if a["lines"] != b["lines"]:
            exact = False
            if pdf_describe.squeeze("".join(a["lines"])) != pdf_describe.squeeze("".join(b["lines"])):
                d = first_difference(a["lines"], b["lines"])
                problems.append(f"{name} PDF page {i + 1} text: {d}")
    if len(problems) == before:
        counts["PDFs with the same pages and text"] += 1
        counts["PDFs with identical lines"] += 1 if exact else 0
        counts["pages"] += recorded["page_count"]
        counts["lines of text"] += sum(len(p["lines"]) for p in recorded["pages"])


def check_drawing(path: Path, original: Path, name: str, problems: list, counts: dict):
    if not path.exists() or not original.exists():
        return
    a = pdf_describe.drawing(original.read_bytes())
    b = pdf_describe.drawing(path.read_bytes())
    for i, (x, y) in enumerate(zip(a, b)):
        counts["pages compared in what they draw"] += 1
        d = first_difference(x, y, f"page {i + 1}")
        if d:
            problems.append(f"{name} drawing: {d}")
        else:
            counts["pages that draw the same"] += 1
            counts["things drawn"] += len(x)


def main() -> int:
    folder = Path(sys.argv[1])
    index = json.loads((GOLDEN / "index.json").read_text(encoding="utf-8"))
    problems: list[str] = []
    counts = {"workbooks identical": 0, "cells": 0, "PDFs with the same pages and text": 0, "PDFs with identical lines": 0,
              "pages": 0, "lines of text": 0, "no file on either side": 0, "pages compared in what they draw": 0,
              "pages that draw the same": 0, "things drawn": 0}
    for name in index["truck"]:
        case = load(GOLDEN / "truck" / (name + ".json.gz"))
        check_workbook(folder / "truck" / (name + ".xlsx"), case["xlsx"], "truck/" + name, problems, counts)
        check_pdf(folder / "truck" / (name + ".pdf"), case["pdf"], "truck/" + name, problems, counts)
        check_drawing(folder / "truck" / (name + ".pdf"), GOLDEN / "pdf" / (name + ".pdf"), "truck/" + name, problems, counts)
    for name in index["pallets"]:
        case = load(GOLDEN / "pallets" / (name + ".json.gz"))
        check_workbook(folder / "pallets" / (name + ".xlsx"), case["xlsx"], "pallets/" + name, problems, counts)
    print(f"cases: {len(index['truck'])} truck reports, {len(index['pallets'])} pallet workbooks")
    for k, v in counts.items():
        print(f"  {k}: {v}")
    print(f"differences: {len(problems)}")
    for p in problems[:60]:
        print("  " + p)
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
