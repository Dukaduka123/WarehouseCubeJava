"""Describes a workbook as a plain document: what a reader of the file sees, sheet by sheet.

Used by ``make_io_exports_golden.py`` (on the original's workbooks) and by
``check_io_exports_cross.py`` (on the workbooks the Java program wrote), so both are read with
the original's own spreadsheet library.

Per sheet: ``title``, ``state``, ``freeze`` (the frozen pane's top left cell or null),
``merged`` (ranges, sorted), ``widths`` (column letter -> width, for every column that has a
width of its own; a range of columns in the file counts for each of its columns), ``heights``
(row -> height, where one is set), ``styles`` (the distinct looks of cells) and ``cells``:
``[address, kind, value, style index]`` for every cell that has a value or a look of its own.
``kind`` is ``n`` number, ``s`` text, ``b`` yes/no, ``f`` formula, ``e`` error value.
"""

from __future__ import annotations

import io
import json

from openpyxl import load_workbook
from openpyxl.utils import get_column_letter


def _color(c):
    if c is None:
        return None
    if c.type == "rgb":
        return "rgb:" + str(c.rgb)
    if c.type == "theme":
        return "theme:" + str(c.theme)
    if c.type == "indexed":
        return "indexed:" + str(c.indexed)
    return str(c.type)


def _style(c) -> dict:
    f, fill, a, b = c.font, c.fill, c.alignment, c.border
    return {
        "number_format": c.number_format,
        "font": {"name": f.name, "size": None if f.sz is None else float(f.sz), "bold": bool(f.b), "italic": bool(f.i),
                 "underline": f.u, "strike": bool(f.strike), "color": _color(f.color)},
        "fill": {"type": fill.fill_type, "fg": _color(fill.fgColor), "bg": _color(fill.bgColor)},
        "alignment": {"horizontal": a.horizontal, "vertical": a.vertical, "wrap": bool(a.wrap_text),
                      "rotation": int(a.text_rotation or 0), "indent": int(a.indent or 0)},
        "border": [getattr(b, side).style if getattr(b, side) is not None else None
                   for side in ("left", "right", "top", "bottom")],
    }


def describe(data: bytes) -> dict:
    wb = load_workbook(io.BytesIO(data))
    sheets = []
    for ws in wb.worksheets:
        styles: list[dict] = []
        index: dict[str, int] = {}
        cells = []
        for row in ws.iter_rows():
            for c in row:
                if c.value is None and not c.has_style:
                    continue
                st = _style(c)
                key = json.dumps(st, sort_keys=True)
                if key not in index:
                    index[key] = len(styles)
                    styles.append(st)
                value = c.value
                if not (value is None or isinstance(value, (str, bool, int, float))):
                    value = str(value)
                cells.append([c.coordinate, c.data_type if value is not None else "n", value, index[key]])
        widths = {}
        for dim in ws.column_dimensions.values():
            if dim.width is None:
                continue
            first = dim.min or dim.index and ws[dim.index + "1"].column
            last = dim.max or first
            for i in range(first, last + 1):
                widths[get_column_letter(i)] = float(dim.width)
        heights = {str(n): float(d.height) for n, d in ws.row_dimensions.items() if d.height is not None}
        sheets.append({
            "title": ws.title, "state": ws.sheet_state, "freeze": ws.freeze_panes,
            "merged": sorted(str(r) for r in ws.merged_cells.ranges),
            "widths": dict(sorted(widths.items(), key=lambda kv: (len(kv[0]), kv[0]))), "heights": heights,
            "styles": styles, "cells": cells,
        })
    return {"sheets": sheets}
