"""Reference results for com.warehousecube.io.Importer, from the original wcapp.importer.

Run from the repository root:

    PYTHONPATH=../WarehouseCubeApp/src ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_io_importer_golden.py

It writes the input files to src/test/resources/golden/io/importer/files/ and one JSON file per
group of cases next to that folder. Each case names its file, the name given to the importer and
the steps taken (open, apply, analyse, commit), with the complete result or the error of each.

Other modes:

    ... make_io_importer_golden.py --casefold      writes the case folding table used by the importer
    ... make_io_importer_golden.py --check-template DIR
        compares the template workbooks found in DIR (written by the Java code) with the
        original's, cell by cell and property by property; exit code 1 when they differ
"""

from __future__ import annotations

import base64
import datetime as dt
import hashlib
import io
import json
import struct
import sys
import zipfile
from pathlib import Path

from wcapp import importer as I

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "src" / "test" / "resources" / "golden" / "io" / "importer"
FILES = OUT / "files"
ORIGINAL = ROOT.parent / "WarehouseCubeApp"


# ------------------------------------------------------------------------------ builders
def xlsx(rows, sheet="Freight", extra_sheets=None, tweak=None) -> bytes:
    from openpyxl import Workbook
    wb = Workbook()
    ws = wb.active
    ws.title = sheet
    for r in rows:
        ws.append(r)
    for name, more in (extra_sheets or {}).items():
        w2 = wb.create_sheet(name)
        for r in more:
            w2.append(r)
    if tweak:
        tweak(wb)
    out = io.BytesIO()
    wb.save(out)
    return out.getvalue()


def xls(rows, sheets=None, tweak=None) -> bytes:
    import xlwt
    wb = xlwt.Workbook()
    for name, sheet_rows in (sheets or {"Old sheet": rows}).items():
        ws = wb.add_sheet(name)
        for r, row in enumerate(sheet_rows):
            for c, v in enumerate(row):
                if isinstance(v, tuple):
                    ws.write(r, c, v[0], v[1])
                elif v is not None:
                    ws.write(r, c, v)
    if tweak:
        tweak(wb)
    out = io.BytesIO()
    wb.save(out)
    return out.getvalue()


MAIN = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
CT_SHEET = "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"
CT_BOOK = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"
CT_STRINGS = "application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml"
CT_STYLES = "application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml"


def sheet_xml(rows_xml: str, dimension: str | None = None, before: str = "", after: str = "") -> str:
    dim = f'<dimension ref="{dimension}"/>' if dimension is not None else ""
    return (f'<?xml version="1.0" encoding="UTF-8" standalone="yes"?>\n<worksheet xmlns="{MAIN}" '
            f'xmlns:r="{REL}">{dim}{before}<sheetData>{rows_xml}</sheetData>{after}</worksheet>')


def styles_xml(custom: dict[int, str], xfs: list[int]) -> str:
    fmts = "".join(f'<numFmt numFmtId="{k}" formatCode="{v}"/>' for k, v in custom.items())
    cells = "".join(f'<xf numFmtId="{n}" fontId="0" fillId="0" borderId="0" xfId="0"/>' for n in xfs)
    return (f'<?xml version="1.0" encoding="UTF-8"?>\n<styleSheet xmlns="{MAIN}">'
            f'<numFmts count="{len(custom)}">{fmts}</numFmts>'
            '<fonts count="1"><font><sz val="11"/><name val="Calibri"/></font></fonts>'
            '<fills count="1"><fill><patternFill patternType="none"/></fill></fills>'
            '<borders count="1"><border><left/><right/><top/><bottom/><diagonal/></border></borders>'
            '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
            f'<cellXfs count="{len(xfs)}">{cells}</cellXfs>'
            '<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles></styleSheet>')


def raw_xlsx(sheets, shared=None, styles=None, date1904=False, drop=(), replace=None, extra_rels="",
             sheet_types=None, workbook_ct=CT_BOOK) -> bytes:
    """A workbook written part by part. ``sheets``: list of (name, state or None, sheet xml)."""
    overrides = [f'<Override PartName="/xl/workbook.xml" ContentType="{workbook_ct}"/>']
    rels = []
    sheet_tags = []
    parts = {}
    for i, (name, state, xml) in enumerate(sheets, start=1):
        st = f' state="{state}"' if state else ""
        sheet_tags.append(f'<sheet name="{name}" sheetId="{i}"{st} r:id="rId{i}"/>')
        kind = (sheet_types or {}).get(name, "worksheet")
        rels.append(f'<Relationship Id="rId{i}" Type="{REL}/{kind}" Target="worksheets/sheet{i}.xml"/>')
        overrides.append(f'<Override PartName="/xl/worksheets/sheet{i}.xml" ContentType="{CT_SHEET}"/>')
        parts[f"xl/worksheets/sheet{i}.xml"] = xml
    if shared is not None:
        overrides.append(f'<Override PartName="/xl/sharedStrings.xml" ContentType="{CT_STRINGS}"/>')
        parts["xl/sharedStrings.xml"] = shared
    if styles is not None:
        overrides.append(f'<Override PartName="/xl/styles.xml" ContentType="{CT_STYLES}"/>')
        parts["xl/styles.xml"] = styles
    pr = '<workbookPr date1904="1"/>' if date1904 else ""
    parts["[Content_Types].xml"] = (
        '<?xml version="1.0" encoding="UTF-8"?>\n<Types xmlns="http://schemas.openxmlformats.org/package/2006/'
        'content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships'
        '+xml"/><Default Extension="xml" ContentType="application/xml"/>' + "".join(overrides) + "</Types>")
    parts["_rels/.rels"] = (
        '<?xml version="1.0" encoding="UTF-8"?>\n<Relationships xmlns="http://schemas.openxmlformats.org/package/'
        f'2006/relationships"><Relationship Id="rId1" Type="{REL}/officeDocument" Target="xl/workbook.xml"/>'
        "</Relationships>")
    parts["xl/workbook.xml"] = (
        f'<?xml version="1.0" encoding="UTF-8"?>\n<workbook xmlns="{MAIN}" xmlns:r="{REL}">{pr}<sheets>'
        + "".join(sheet_tags) + "</sheets></workbook>")
    parts["xl/_rels/workbook.xml.rels"] = (
        '<?xml version="1.0" encoding="UTF-8"?>\n<Relationships xmlns="http://schemas.openxmlformats.org/package/'
        '2006/relationships">' + "".join(rels) + extra_rels + "</Relationships>")
    for name, text in (replace or {}).items():
        parts[name] = text
    out = io.BytesIO()
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as z:
        for name, text in parts.items():
            if name in drop:
                continue
            z.writestr(name, text if isinstance(text, bytes) else text.encode("utf-8"))
    return out.getvalue()


def cells(*values) -> str:
    """A row's cells: text as inline strings, numbers as written."""
    out = []
    for v in values:
        if v is None:
            out.append("<c/>")
        elif isinstance(v, str):
            out.append(f'<c t="inlineStr"><is><t>{v}</t></is></c>')
        else:
            out.append(f"<c><v>{v}</v></c>")
    return "".join(out)


def rows_xml(*rows, numbered=True) -> str:
    return "".join((f'<row r="{i}">' if numbered else "<row>") + cells(*r) + "</row>"
                   for i, r in enumerate(rows, start=1))


# ------------------------------------------------------------------------------ recording
def jsonable(v):
    if isinstance(v, dict):
        return {str(k): jsonable(x) for k, x in v.items()}
    if isinstance(v, (list, tuple)):
        return [jsonable(x) for x in v]
    if isinstance(v, set):
        return sorted(jsonable(x) for x in v)
    return v


def tables(sheets: dict) -> dict:
    out = {}
    for name, t in sheets.items():
        if isinstance(t, I.ImportFailure):
            out[name] = {"failure": str(t)}
        else:
            out[name] = {"columns": t[0], "rows": t[1], "numbers": t[2]}
    return out


def tidy_commit(result: dict) -> dict:
    """Line identities are random: they are replaced by their position, also where pallets refer to them."""
    ids = {line["id"]: f"L{i}" for i, line in enumerate(result["lines"])}
    assert len(ids) == len(result["lines"])
    for line in result["lines"]:
        assert line["id"].startswith("f-") and len(line["id"]) == 12
        line["id"] = ids[line["id"]]
    for pallet in result["pallets"]:
        for c in pallet["contents"]:
            c["line_id"] = ids[c["line_id"]]
    return result


def error_of(e: Exception) -> dict:
    return {"error": {"type": type(e).__name__, "message": str(e)}}


class Recorder:
    def __init__(self):
        self.groups: dict[str, list] = {}
        self.names: set[str] = set()
        self.messages: set[str] = set()

    def save(self, name: str, data: bytes) -> str:
        FILES.mkdir(parents=True, exist_ok=True)
        (FILES / name).write_bytes(data)
        return name

    def collect(self, v):
        if isinstance(v, dict):
            for k, x in v.items():
                if k in ("message", "failure") and isinstance(x, str):
                    self.messages.add(x)
                elif k == "notes":
                    self.messages.update(x)
                else:
                    self.collect(x)
        elif isinstance(v, list):
            for x in v:
                self.collect(x)

    def case(self, group: str, name: str, filename: str, data, steps: list, stored_as: str | None = None):
        """``data``: bytes (stored as a file) or {"zeros": n} / {"repeat": [head, line, n]} (made in the test)."""
        assert name not in self.names, name
        self.names.add(name)
        case = {"name": name, "filename": filename, "steps": steps, "results": []}
        if isinstance(data, dict):
            case["generate"] = data
            if "zeros" in data:
                data = bytes(data["zeros"])
            else:
                head, line, n = data["repeat"]
                data = (head + line * n).encode("utf-8")
        else:
            ext = Path(filename).suffix if filename else ".bin"
            case["file"] = self.save(stored_as or (name + (ext or ".bin")), data)
        imp = None
        for step in steps:
            op = step["op"]
            try:
                if op == "open":
                    imp = I.Import(filename, data)
                    res = {"result": {"sheet": imp.sheet, "filename": imp.filename, "tables": tables(imp.sheets)}}
                elif op == "open_brief":
                    imp = I.Import(filename, data)
                    res = {"result": {"sheet": imp.sheet, "filename": imp.filename,
                                      "rows": len(imp.sheets[imp.sheet][1])}}
                elif op == "read":
                    res = {"result": tables(I.read_file(filename, data))}
                elif imp is None:
                    res = {"skipped": True}
                elif op == "apply":
                    imp.apply(step["opts"])
                    res = {"result": {"sheet": imp.sheet, "length_unit": imp.length_unit,
                                      "weight_unit": imp.weight_unit,
                                      "overrides": {str(k): v for k, v in imp.overrides.items()}}}
                elif op == "analyse":
                    res = {"result": jsonable(imp.analyse())}
                elif op == "public":
                    res = {"result": jsonable(I.public(imp.analyse()))}
                elif op == "digest":
                    r = jsonable(imp.analyse())
                    r["token"] = "imp-x"
                    text = json.dumps(r)
                    res = {"result": {"sha1": hashlib.sha1(text.encode("utf-8")).hexdigest(), "length": len(text),
                                      "summary": r["summary"], "rows": len(r["rows"]),
                                      "rows_truncated": r["rows_truncated"], "issues": len(r["issues"]),
                                      "issues_truncated": r["issues_truncated"]}}
                elif op == "commit":
                    res = {"result": jsonable(tidy_commit(imp.commit(step["skip_invalid"])))}
                else:
                    raise AssertionError(op)
            except Exception as e:      # every error is part of the reference
                res = error_of(e)
            self.collect(res)
            case["results"].append(res)
        self.groups.setdefault(group, []).append(case)
        return case

    def write(self):
        OUT.mkdir(parents=True, exist_ok=True)
        for group, cases in self.groups.items():
            (OUT / f"{group}.json").write_text(json.dumps({"cases": cases}, ensure_ascii=False, separators=(",", ":")),
                                               encoding="utf-8")


OPEN = {"op": "open"}
ANALYSE = {"op": "analyse"}
BRIEF = {"op": "open_brief"}


def apply(**opts):
    return {"op": "apply", "opts": opts}


def commit(skip=False):
    return {"op": "commit", "skip_invalid": skip}


FULL = [OPEN, ANALYSE, commit(False), commit(True)]


def csvb(text: str, encoding="utf-8") -> bytes:
    return text.encode(encoding)


HEADER = ["SKU", "Product description", "Quantity", "Length (in)", "Width (in)", "Height (in)", "Weight (lb)",
          "Stackable", "Upright only", "Floor only", "Fragile", "Max stacking layers", "Max stacking weight (lb)",
          "Destination", "Priority", "Order number", "Product category", "Handling restrictions"]
ROWS = [
    ["A-1", "Carton A", 10, 24, 16, 16, 28, "yes", "no", "no", "no", "", "", "Chicago", 0, "SO-1", "General", ""],
    ["P-1", "Pallet", 4, 48, 40, 50, 950, "yes", "yes", "no", "no", 2, 1000, "Chicago", 1, "SO-1", "Grocery", "Keep upright"],
    ["D-1", "Drum", 2, 24, 24, 35, 420, "no", "yes", "yes", "no", "", "", "Columbus", 0, "SO-2", "Chemicals", "Floor only"],
]


# ------------------------------------------------------------------------------ the cases
def original_tests(R: Recorder):
    g = "suite"
    R.case(g, "t_units_from_headers", "m.xlsx", xlsx([HEADER] + ROWS), FULL + [{"op": "public"}])
    rows = [["sku", "qty", "length", "width", "height", "weight"], ["A", 2, 24, 16, 16, 30]]
    R.case(g, "t_units_never_guessed", "m.xlsx", xlsx(rows),
           [OPEN, ANALYSE, commit(), apply(length_unit="ft", weight_unit="kg"), ANALYSE, commit()])
    for unit in ("in", "ft", "cm", "mm", "m"):
        R.case(g, f"t_length_unit_{unit}", "m.csv", csvb("sku,length,width,height\nA,2,3,4\n"),
               [OPEN, ANALYSE, commit(), apply(length_unit=unit), ANALYSE, commit()], stored_as="t_length_unit.csv")
    for unit in ("lb", "kg"):
        R.case(g, f"t_weight_unit_{unit}", "m.csv", csvb("sku,length_cm,width_cm,height_cm,weight\nA,2,3,4,10\n"),
               [OPEN, ANALYSE, commit(), apply(weight_unit=unit), ANALYSE, commit()], stored_as="t_weight_unit.csv")
    R.case(g, "t_no_weight_column", "m.csv", csvb("sku,length_cm,width_cm,height_cm\nA,2,3,4\n"), FULL)
    R.case(g, "t_inconsistent_units", "m.csv", csvb("sku,length (in),width (cm),height (in)\nA,2,3,4\n"),
           [OPEN, ANALYSE, commit(), commit(True), apply(length_unit="cm"), ANALYSE, commit()])
    rows = [HEADER, ["A", "x", 1, 10, 10, 10, "", "yes", "", "", "", "", "", "", "", "", "", ""],
            ["B", "y", 1, 10, 10, 10, 0, "yes", "", "", "", "", "", "", "", "", "", ""]]
    R.case(g, "t_missing_weight", "m.xlsx", xlsx(rows), FULL)
    text = ("sku,qty,length_cm,width_cm,height_cm,weight_kg,stackable,max layers\n"
            "OK,2,10,10,10,1,yes,\n"
            "NOLEN,2,,10,10,1,yes,\n"
            "NEG,2,10,-5,10,1,yes,\n"
            "TEXT,2,10,10,abc,1,yes,\n"
            "QTY,1.5,10,10,10,1,yes,\n"
            "BOOL,1,10,10,10,1,maybe,\n"
            "LAYERS,1,10,10,10,1,yes,0\n"
            "HUGE,1,99999,10,10,1,yes,\n")
    R.case(g, "t_invalid_records", "m.csv", csvb(text), FULL)
    R.case(g, "t_corrections", "m.csv", csvb("sku,length_cm,width_cm,height_cm\nA,,10,10\nB,5,5,5\n"),
           [OPEN, ANALYSE, apply(overrides={"2": {"length": "12,5"}}), ANALYSE, commit()])
    rows = [["Artikel", "Lang", "Breit", "Hoch", "Stk"], ["X1", 100, 50, 40, 7]]
    R.case(g, "t_mapping_by_hand", "m.xlsx", xlsx(rows),
           [OPEN, ANALYSE, commit(),
            apply(mapping={"sku": "Artikel", "length": "Lang", "width": "Breit", "height": "Hoch", "quantity": "Stk"},
                  length_unit="cm"), ANALYSE, commit(),
            apply(mapping={"length": "No such column"}), apply(mapping={"colour": "Lang"}), ANALYSE])
    R.case(g, "t_duplicates", "m.csv", csvb("sku,length_cm,width_cm,height_cm\nA,10,10,10\nA,10,10,10\nA,20,10,10\n"),
           FULL)
    data = xlsx([["Notes"], ["nothing to see"]], sheet="Cover",
                extra_sheets={"Load": [["sku", "length_cm", "width_cm", "height_cm"], ["Z", 1, 2, 3]]})
    R.case(g, "t_worksheet_choice", "m.xlsx", data,
           [OPEN, ANALYSE, apply(sheet="Cover"), ANALYSE, commit(), apply(sheet="Nope"), ANALYSE,
            apply(sheet="Load"), ANALYSE, commit()])
    R.case(g, "t_old_xls", "old.xls", xls([["sku", "qty", "length_cm", "width_cm", "height_cm", "weight_kg"],
                                           ["OLD", 3, 50, 40, 30, 12.5]]), FULL)
    R.case(g, "t_semicolons_decimal_commas", "m.csv",
           "sku;length_cm;width_cm;height_cm;weight_kg\nA;12,5;10;10;1,25\n".encode("cp1252"), FULL)
    for i, (name, data) in enumerate((("x.xlsx", b"not a workbook"), ("x.pdf", b"%PDF-1.4"), ("x.csv", b"\n\n"))):
        R.case(g, f"t_unreadable_{i}", name, data, [OPEN, {"op": "read"}])
    R.case(g, "t_unreadable_empty", "x.csv", {"zeros": 0}, [OPEN, {"op": "read"}])
    R.case(g, "t_blank_rows", "m.csv", csvb("sku,length_cm,width_cm,height_cm\n\nA,1,1,1\n\nB,,1,1\n"), FULL)
    for units in ("imperial", "metric"):
        R.case(g, f"t_template_{units}", "t.xlsx", I.template_xlsx(units), FULL)
        R.case(g, f"t_template_csv_{units}", "t.csv", I.template_csv(units), FULL)
    R.case(g, "t_template_no_examples", "t.xlsx", I.template_xlsx("imperial", examples=False), FULL)
    R.case(g, "t_template_extra_rows", "t.xlsx",
           I.template_xlsx("metric", True, [["X-1", "Extra", 3, 10.5, 20, 30, 4.25, "no", "", "", "no", "fixed", "no",
                                            "no", "Köln", 1, 0, "SO-9", "Misc", "crate", "", "", "", ""]]), FULL)
    rows = [["Store SKU", "Product", "Size (W x D x H)", "Weight (lb)", "UPC"],
            ["1013219493", "Sink base cabinet", "W 33 x D 24 x H 34.5 in", 62, "0094803182537"],
            ["1013219499", "Pantry cabinet", "W 18 x D 24 x H 96 in (est.)", 160, "0094803181547"],
            ["1015196550", "Door handle", "W 4 x H 5 in", 1, "0768231307823"]]
    R.case(g, "t_size_column", "m.xlsx", xlsx(rows),
           [OPEN, ANALYSE, commit(), commit(True), apply(overrides={"4": {"size": "W 4 x D 1 x H 5 in"}}), ANALYSE,
            commit()])
    R.case(g, "t_size_without_units", "m.csv", csvb("sku,dimensions\nA,48 x 40 x 50\n"),
           [OPEN, ANALYSE, commit(), apply(length_unit="in"), ANALYSE, commit()])


def example_files(R: Recorder):
    g = "examples"
    for path in sorted((ROOT / "examples").iterdir()):
        R.case(g, "ex_" + path.stem.replace("-", "_") + "_" + path.suffix[1:], path.name, path.read_bytes(), FULL,
               stored_as="ex_" + path.name)
    for path in sorted((ORIGINAL / "frontend" / "e2e" / "fixtures").iterdir()):
        steps = FULL + [apply(length_unit="in", weight_unit="lb"), ANALYSE, commit(), commit(True),
                        apply(length_unit="cm", weight_unit="kg"), ANALYSE]
        R.case(g, "e2e_" + path.stem.replace("-", "_"), path.name, path.read_bytes(), steps,
               stored_as="e2e_" + path.name)


def units(R: Recorder):
    g = "units"
    base = "A,2,3,4,5,1,9\nB,20,30,40,50,2,90\n"
    headers = {
        "u_len_in_words": "sku,Length (inches),Width (inch),Height in,Weight (pounds),Qty,Max load lbs",
        "u_len_quote": 'sku,"Length ("")","Width ("")","Height ("")",Weight lb,Qty,Max load (lb)',
        "u_len_ft": "sku,Length ft,Width (feet),Height [foot],Weight (kilograms),Qty,Max load kilos",
        "u_len_ft_quote": "sku,Length ('),Width ('),Height ('),Weight kgs,Qty,Max load (kilo)",
        "u_len_cm": "sku,length_cm,Width (centimeters),Height centimetre,weight_kg,Qty,max_load_kg",
        "u_len_mm": "sku,Length [mm],Width millimeters,Height (millimetres),Weight (kilogram),Qty,Max load kg",
        "u_len_m": "sku,Length (m),Width meters,Height metres,Weight (lbs),Qty,Max load (pound)",
        "u_len_m2": "sku,Length: metre,Width. meter,\"Height, m\",Weight,Qty,Max load",
        "u_two_units_one_header": "sku,Length (in/cm),Width (in),Height (in),Weight (lb/kg),Qty,Max load",
        "u_mixed_len": "sku,Length (in),Width (cm),Height (mm),Weight (lb),Qty,Max load (kg)",
        "u_weight_only_maxload": "sku,Length (cm),Width (cm),Height (cm),Wt,Qty,Max load (kg)",
        "u_none": "sku,Length,Width,Height,Weight,Qty,Max load",
    }
    for name, header in headers.items():
        R.case(g, name, name + ".csv", csvb(header + "\n" + base),
               [OPEN, ANALYSE, commit(), apply(length_unit="mm"), ANALYSE, commit(), apply(weight_unit="lb"), ANALYSE,
                commit(), commit(True), apply(length_unit="in", weight_unit="kg"), ANALYSE, commit()])
    R.case(g, "u_unknown_units", "m.csv", csvb(headers["u_none"] + "\n" + base),
           [OPEN, apply(length_unit="yd"), apply(weight_unit="st"), apply(length_unit="in", weight_unit="oz"), ANALYSE,
            apply(length_unit=None, weight_unit=None), ANALYSE])
    R.case(g, "u_stack_height", "m.csv",
           csvb("sku,Length (cm),Width (cm),Height (cm),Max stack height (in),rotation\nA,10,10,10,20,upright\n"
                "B,10,10,50,1,fixed\nC,10,10,50,1,any\nD,10,10,10,0,any\nE,10,10,10,x,any\n"),
           FULL + [apply(length_unit="cm"), ANALYSE, commit(True)])
    sizes = ("sku,size,weight (kg)\nA,48 x 40 x 50 in,1\nB,120 x 80 x 100 cm,2\nC,W 1 x D 2 x H 3 ft,3\n"
             "D,L 1000 x W 500 x H 200 mm,\nE,1 x 2 x 3 m,0\n")
    R.case(g, "u_size_each_cell_own_unit", "m.csv", csvb(sizes), FULL + [apply(length_unit="in"), ANALYSE, commit()])
    R.case(g, "u_size_some_without_unit", "m.csv", csvb("sku,size\nA,48 x 40 x 50 in\nB,10 x 20 x 30\n"),
           FULL + [apply(length_unit="cm"), ANALYSE, commit()])
    R.case(g, "u_size_with_stack_height", "m.csv",
           csvb("sku,size,max stack height\nA,48 x 40 x 50 in,100\nB,10 x 20 x 30 in,10\n"),
           FULL + [apply(length_unit="in"), ANALYSE, commit(), commit(True)])
    R.case(g, "u_size_and_two_columns", "m.csv",
           csvb("sku,size,length (cm),width (cm)\nA,48 x 40 x 50 in,1,2\nB,10 by 20 BY 30,3,4\nC,,5,6\n"),
           FULL + [apply(mapping={"height": "width (cm)"}), ANALYSE, commit(True)])
    R.case(g, "u_size_header_unit", "m.csv",
           csvb("sku,Dimensions (cm),weight_lb\nA,48 x 40 x 50,1\nB,10 x 20 x 30 in,2\n"), FULL)


def headers(R: Recorder):
    g = "headers"
    R.case(g, "h_title_row", "m.xlsx",
           xlsx([["Freight list for week 12"], [], ["SKU", "Length (cm)", "Width (cm)", "Height (cm)"], ["A", 1, 2, 3]]),
           FULL + [apply(mapping={"sku": "Freight list for week 12"}), ANALYSE])
    R.case(g, "h_blank_first_rows", "m.xlsx",
           xlsx([[], [None, None], ["SKU", "Length (cm)", "Width (cm)", "Height (cm)"], [], ["A", 1, 2, 3], [],
                 ["B", 4, 5, 6]]), FULL)
    R.case(g, "h_duplicate_headers", "m.csv",
           csvb("sku,Length (cm),Length (cm),Width (cm),Height (cm),sku,Length (cm)\nA,1,2,3,4,B,5\n"),
           FULL + [apply(mapping={"length": "Length (cm) (2)", "sku": "sku (2)"}), ANALYSE, commit()])
    R.case(g, "h_empty_header_cells", "m.csv", csvb("sku,,Length (cm),,Width (cm),Height (cm),,\nA,x,1,y,2,3,z,w\n"),
           FULL + [apply(mapping={"name": "Column 2", "description": "Column 4"}), ANALYSE, commit()])
    R.case(g, "h_unknown_columns", "m.csv", csvb("foo,bar,baz\n1,2,3\n4,5,6\n"),
           FULL + [apply(mapping={"length": "foo", "width": "bar"}), ANALYSE, commit(),
                   apply(mapping={"height": "baz"}), ANALYSE, commit(), apply(length_unit="m"), ANALYSE, commit(),
                   apply(mapping={"height": None}), ANALYSE, apply(mapping={"height": ""}), ANALYSE])
    R.case(g, "h_short_and_long_rows", "m.csv", csvb("sku,length_cm,width_cm,height_cm\nA,1\nB,1,2,3,4,5,6\nC,1,2,3\n"),
           FULL)
    R.case(g, "h_messy_names", "m.csv",
           csvb("  Item-No ,PRODUCT_NAME,  Qty  ,L (cm),W/cm,H - cm,Gross Weight [kg],Can-Stack,MAX_LAYERS,"
                "This Side Up,Ship To,PO #,Class,Remarks:,Unit Wt. (lbs)\nA,n,1,1,2,3,4,y,2,n,X,P,C,R,9\n"), FULL)
    R.case(g, "h_alternative_names", "m.xlsx",
           xlsx([["Item No", "Product Name", "Qty", "L (cm)", "W (cm)", "H (cm)", "Gross Weight (kg)", "Can Stack",
                  "Max Layers", "This Side Up", "Ship To", "PO Number", "Class", "Remarks"],
                 ["I-1", "Thing", 3, 30, 20, 10, 2.5, "Y", 3, "N", "Lyon", "PO-7", "Tools", "none"]]), FULL)
    R.case(g, "h_header_only", "m.csv", csvb("sku,length_cm,width_cm,height_cm\n"), FULL)
    R.case(g, "h_all_fields", "m.csv",
           csvb("sku,name,description,quantity,length (cm),width (cm),height (cm),weight (kg),stackable,max load (kg),"
                "max stack,max stack height (cm),fragile,floor only,upright,rotation,freight type,category,destination,"
                "stop,priority,order number,handling,order line,qty packed,qty remaining,packing status,pallet label,"
                "pallet barcode,pallet status,size\n"
                "S1,N1,D1,10,40,30,20,5,yes,50,3,100,no,no,no,any,carton,Cat,Dest,2,5,SO-1,Handle,1,4,6,in packing,"
                "P1,BC1,open,1 x 2 x 3\n"
                "S2,,D2,10,40,30,20,5,no,50,3,100,yes,yes,yes,any,pallet,Cat,Dest,1,-2,SO-1,,2,10,0,packed,P1,BC1,"
                "complete,\n"), FULL + [{"op": "public"}])


def cell_types(R: Recorder):
    g = "cells"
    H = ["sku", "length_cm", "width_cm", "height_cm", "value", "note"]
    values = [
        ("int", 24), ("float", 24.5), ("whole_float", 24.0), ("big_int", 10 ** 15), ("bigger_int", 12345678901234567890),
        ("big_float", 1e20), ("below_limit", 999999999999999.0), ("tiny", 1e-7), ("sum", 0.1 + 0.2), ("negative", -3),
        ("neg_float", -3.25), ("zero", 0), ("true", True), ("false", False), ("none", None),
        ("datetime", dt.datetime(2024, 1, 15, 13, 30, 5)), ("date", dt.date(2024, 2, 29)),
        ("time", dt.time(7, 5, 9)), ("timedelta", dt.timedelta(days=1, hours=2, minutes=3)),
        ("micro", dt.datetime(2024, 1, 15, 13, 30, 5, 250000)),
        ("formula", "=1+2"), ("error", "#N/A"), ("spaces", "  padded  "), ("newline", "two\nlines"),
        ("unicode", "Größe ‒ 日本語 – ñ"), ("text_number", "1,234.5"), ("text_number_eu", "1.234,5"),
        ("decimal_comma", "12,5"), ("space_thousands", "1 234,5"), ("nbsp", "1\u00a0234"), ("padded_number", " 7 "),
        ("empty_text", ""), ("tab", "\tx\t"), ("yes", "Yes"), ("emoji", "📦 box"),
    ]
    rows = [H] + [[name, 10, 10, 10, v, "n"] for name, v in values]
    R.case(g, "c_openpyxl_types", "m.xlsx", xlsx(rows),
           [OPEN, ANALYSE, apply(mapping={"quantity": "value"}), ANALYSE, commit(True),
            apply(mapping={"quantity": None, "weight": "value"}, weight_unit="kg"), ANALYSE, commit(True),
            apply(mapping={"weight": None, "stackable": "value"}), ANALYSE,
            apply(mapping={"stackable": None, "name": "value"}), ANALYSE, commit(True)])

    def tweak(wb):
        ws = wb["Freight"]
        ws.merge_cells("B3:C3")
        ws.merge_cells("A5:A6")
        ws.row_dimensions[4].hidden = True
        ws.column_dimensions["C"].hidden = True
        ws["E2"].number_format = "0.00%"
        ws["E3"].number_format = '0.0 "kg"'
        ws["E4"].number_format = "yyyy-mm-dd"
        ws["E5"].number_format = "[h]:mm:ss"
        ws["E6"].number_format = "#,##0.00"
        ws["E7"].number_format = '#,##0 "days"'
        ws["E8"].number_format = "h:mm"
        ws["E9"].number_format = "@"
        ws["E10"].number_format = "d-mmm-yy"
        ws["E11"].number_format = "mm:ss"
        hidden = wb.create_sheet("Hidden")
        hidden.append(["sku", "length_cm", "width_cm", "height_cm"])
        hidden.append(["H", 1, 1, 1])
        hidden.sheet_state = "hidden"
        very = wb.create_sheet("Very")
        very.append(["sku", "length_cm", "width_cm", "height_cm"])
        very.sheet_state = "veryHidden"
        wb.create_sheet("Empty")
    rows = [H, ["a", 1, 2, 3, 0.25, ""], ["b", 5, None, 3, 12.5, ""], ["c", 1, 2, 3, 45000, "hidden row"],
            ["d", 1, 2, 3, 1.5, ""], [None, 1, 2, 3, 1234.5, "merged sku"], ["e", 1, 2, 3, 30, ""],
            ["f", 1, 2, 3, 0.75, ""], ["g", 1, 2, 3, 77, ""], ["h", 1, 2, 3, 45000.25, ""], ["i", 1, 2, 3, 0.5, ""]]
    R.case(g, "c_formats_merged_hidden", "m.xlsx", xlsx(rows, tweak=tweak),
           FULL + [apply(sheet="Hidden"), apply(sheet="Empty"), apply(mapping={"quantity": "value"}), ANALYSE])

    # ---- stored values written by hand: formulas with their last result, every cell type
    styles = styles_xml({164: "yyyy-mm-dd hh:mm:ss", 165: "[h]:mm:ss", 166: "0.0 &quot;kg&quot;",
                         167: "#,##0 &quot;days&quot;", 168: "[$-409]d\\-mmm\\-yy;@", 169: "0.0\\m", 170: "[mm]:ss.00",
                         171: "General", 172: "[Red]0.00;[Blue]yyyy", 173: "0_d", 174: "[ss]"},
                        [0, 14, 164, 165, 166, 167, 168, 169, 170, 20, 22, 46, 9, 171, 172, 173, 174, 45, 47, 21, 18, 2000])
    shared = (f'<?xml version="1.0" encoding="UTF-8"?>\n<sst xmlns="{MAIN}" count="9" uniqueCount="9">'
              "<si><t>sku</t></si><si><t>length_cm</t></si><si><t>width_cm</t></si><si><t>height_cm</t></si>"
              "<si><t>value</t></si>"
              '<si><r><rPr><b/></rPr><t>Bold</t></r><r><t xml:space="preserve"> and plain</t></r>'
              "<rPh sb=\"0\" eb=\"1\"><t>phonetic</t></rPh></si>"
              "<si><t>line_x000D_break and x005F_ marker</t></si><si><t/></si>"
              '<si><t>plain</t><r><t>+run</t></r></si></sst>')

    def row(n, sku, value_cell):
        return (f'<row r="{n}"><c r="A{n}" t="inlineStr"><is><t>{sku}</t></is></c><c r="B{n}"><v>10</v></c>'
                f'<c r="C{n}"><v>20</v></c><c r="D{n}"><v>30</v></c>{value_cell}</row>')
    value_cells = [
        ("formula_number", '<c r="E{n}"><f>1+2</f><v>3</v></c>'),
        ("formula_float", '<c r="E{n}"><f>10/4</f><v>2.5</v></c>'),
        ("formula_text", '<c r="E{n}" t="str"><f>"a"&amp;"b"</f><v> ab </v></c>'),
        ("formula_bool", '<c r="E{n}" t="b"><f>1=1</f><v>1</v></c>'),
        ("formula_error", '<c r="E{n}" t="e"><f>1/0</f><v>#DIV/0!</v></c>'),
        ("formula_no_value", '<c r="E{n}"><f>A1</f></c>'),
        ("formula_empty_value", '<c r="E{n}"><f>A1</f><v></v></c>'),
        ("bool_false", '<c r="E{n}" t="b"><v>0</v></c>'),
        ("shared_rich", '<c r="E{n}" t="s"><v>5</v></c>'),
        ("shared_escape", '<c r="E{n}" t="s"><v>6</v></c>'),
        ("shared_empty", '<c r="E{n}" t="s"><v>7</v></c>'),
        ("shared_plain_run", '<c r="E{n}" t="s"><v>8</v></c>'),
        ("inline_rich", '<c r="E{n}" t="inlineStr"><is><r><t>in</t></r><r><t>line</t></r></is></c>'),
        ("inline_empty", '<c r="E{n}" t="inlineStr"><is><t></t></is></c>'),
        ("inline_none", '<c r="E{n}" t="inlineStr"/>'),
        ("inline_with_v", '<c r="E{n}" t="inlineStr"><v>ignored</v><is><t>kept</t></is></c>'),
        ("number_exp", '<c r="E{n}"><v>1E+20</v></c>'),
        ("number_exp_small", '<c r="E{n}"><v>1.5E-3</v></c>'),
        ("number_point_zero", '<c r="E{n}"><v>24.0</v></c>'),
        ("number_long_fraction", '<c r="E{n}"><v>1.2345678899999999</v></c>'),
        ("number_17_digits", '<c r="E{n}"><v>0.30000000000000004</v></c>'),
        ("number_big_whole", '<c r="E{n}"><v>123456789012345678901234567890</v></c>'),
        ("number_e15", '<c r="E{n}"><v>1E+15</v></c>'),
        ("number_below_e15", '<c r="E{n}"><v>999999999999999.0</v></c>'),
        ("number_negative_zero", '<c r="E{n}"><v>-0.0</v></c>'),
        ("number_plus", '<c r="E{n}"><v>+7</v></c>'),
        ("number_leading_zeros", '<c r="E{n}"><v>007</v></c>'),
        ("date_builtin_14", '<c r="E{n}" s="1"><v>45306</v></c>'),
        ("date_with_time", '<c r="E{n}" s="2"><v>45306.5628125</v></c>'),
        ("date_millis", '<c r="E{n}" s="2"><v>45306.56281828704</v></c>'),
        ("date_serial_1", '<c r="E{n}" s="1"><v>1</v></c>'),
        ("date_serial_59", '<c r="E{n}" s="1"><v>59</v></c>'),
        ("date_serial_60", '<c r="E{n}" s="1"><v>60</v></c>'),
        ("date_serial_61", '<c r="E{n}" s="1"><v>61</v></c>'),
        ("date_zero", '<c r="E{n}" s="1"><v>0</v></c>'),
        ("date_zero_float", '<c r="E{n}" s="1"><v>0.0</v></c>'),
        ("date_fraction_only", '<c r="E{n}" s="1"><v>0.75</v></c>'),
        ("date_almost_one", '<c r="E{n}" s="2"><v>0.999999999</v></c>'),
        ("date_one_and_almost", '<c r="E{n}" s="2"><v>1.999999999</v></c>'),
        ("date_negative", '<c r="E{n}" s="2"><v>-1.25</v></c>'),
        ("date_negative_whole", '<c r="E{n}" s="1"><v>-400</v></c>'),
        ("date_too_large", '<c r="E{n}" s="1"><v>2958466</v></c>'),
        ("date_last", '<c r="E{n}" s="2"><v>2958465.999</v></c>'),
        ("date_huge", '<c r="E{n}" s="1"><v>1E+300</v></c>'),
        ("date_huge_whole", '<c r="E{n}" s="1"><v>99999999999999999999</v></c>'),
        ("date_before_year_1", '<c r="E{n}" s="1"><v>-700000</v></c>'),
        ("duration", '<c r="E{n}" s="3"><v>1.5</v></c>'),
        ("duration_whole", '<c r="E{n}" s="3"><v>2</v></c>'),
        ("duration_small", '<c r="E{n}" s="3"><v>0.0011574074074074073</v></c>'),
        ("duration_millis", '<c r="E{n}" s="3"><v>0.00000123456</v></c>'),
        ("duration_half_ms", '<c r="E{n}" s="3"><v>1.0000000057870370</v></c>'),
        ("duration_negative", '<c r="E{n}" s="3"><v>-0.25</v></c>'),
        ("duration_negative_ms", '<c r="E{n}" s="3"><v>-1.00000123</v></c>'),
        ("duration_many_days", '<c r="E{n}" s="3"><v>400.999999999</v></c>'),
        ("duration_too_long", '<c r="E{n}" s="3"><v>1E+10</v></c>'),
        ("duration_builtin_46", '<c r="E{n}" s="11"><v>0.5</v></c>'),
        ("duration_mm", '<c r="E{n}" s="8"><v>0.01</v></c>'),
        ("duration_ss", '<c r="E{n}" s="16"><v>3</v></c>'),
        ("quoted_kg", '<c r="E{n}" s="4"><v>12.5</v></c>'),
        ("quoted_days", '<c r="E{n}" s="5"><v>12</v></c>'),
        ("locale_date", '<c r="E{n}" s="6"><v>45000</v></c>'),
        ("escaped_m", '<c r="E{n}" s="7"><v>2.5</v></c>'),
        ("time_h_mm", '<c r="E{n}" s="9"><v>0.5</v></c>'),
        ("time_h_mm_on_date", '<c r="E{n}" s="9"><v>45000.5</v></c>'),
        ("datetime_22", '<c r="E{n}" s="10"><v>36526.25</v></c>'),
        ("percent", '<c r="E{n}" s="12"><v>0.5</v></c>'),
        ("custom_general", '<c r="E{n}" s="13"><v>44000</v></c>'),
        ("second_section_date", '<c r="E{n}" s="14"><v>44000</v></c>'),
        ("underscore_d", '<c r="E{n}" s="15"><v>44000</v></c>'),
        ("mm_ss", '<c r="E{n}" s="17"><v>0.25</v></c>'),
        ("mmss_0", '<c r="E{n}" s="18"><v>0.123456</v></c>'),
        ("h_mm_ss", '<c r="E{n}" s="19"><v>1.000011574</v></c>'),
        ("am_pm", '<c r="E{n}" s="20"><v>0.99</v></c>'),
        ("unknown_builtin", '<c r="E{n}" s="21"><v>44000</v></c>'),
        ("style_beyond_list", '<c r="E{n}" s="40"><v>44000</v></c>'),
        ("iso_date", '<c r="E{n}" t="d"><v>2024-03-05</v></c>'),
        ("iso_datetime", '<c r="E{n}" t="d"><v>2024-03-05T14:15:16Z</v></c>'),
        ("iso_datetime_ms", '<c r="E{n}" t="d"><v>2024-03-05T14:15:16.057</v></c>'),
        ("iso_time", '<c r="E{n}" t="d"><v>14:15</v></c>'),
        ("iso_time_s", '<c r="E{n}" t="d"><v>T14:15:16.5</v></c>'),
        ("iso_duration", '<c r="E{n}" t="d"><v>PT30H15M10.5S</v></c>'),
        ("iso_duration_m", '<c r="E{n}" t="d"><v>PT90M</v></c>'),
        ("unknown_type", '<c r="E{n}" t="zz"><v> raw </v></c>'),
        ("text_in_v", '<c r="E{n}" t="str"><v>1,5</v></c>'),
        ("entities", '<c r="E{n}" t="inlineStr"><is><t>&lt;a&gt; &amp; &quot;b&quot; &#233;</t></is></c>'),
    ]
    body = ('<row r="1"><c r="A1" t="s"><v>0</v></c><c r="B1" t="s"><v>1</v></c><c r="C1" t="s"><v>2</v></c>'
            '<c r="D1" t="s"><v>3</v></c><c r="E1" t="s"><v>4</v></c></row>'
            + "".join(row(n, name, cell.replace("{n}", str(n))) for n, (name, cell) in enumerate(value_cells, start=2)))
    for epoch, date1904 in (("1900", False), ("1904", True)):
        R.case(g, f"c_stored_values_{epoch}", "m.xlsx",
               raw_xlsx([("Data", None, sheet_xml(body))], shared=shared, styles=styles, date1904=date1904),
               [OPEN, ANALYSE, apply(mapping={"name": "value"}), ANALYSE, apply(mapping={"name": None, "quantity": "value"}),
                ANALYSE])
    for bad, cell in (("iso_invalid", '<c r="E2" t="d"><v>yesterday</v></c>'),
                      ("iso_bad_month", '<c r="E2" t="d"><v>2024-13-05</v></c>'),
                      ("number_text", '<c r="E2"><v>abc</v></c>'),
                      ("number_infinite", '<c r="E2"><v>1E+999</v></c>'),
                      ("shared_missing", '<c r="E2" t="s"><v>99</v></c>'),
                      ("bad_coordinate", '<c r="5"><v>1</v></c>')):
        R.case(g, f"c_bad_{bad}", "m.xlsx",
               raw_xlsx([("Data", None, sheet_xml('<row r="1">' + cells("sku", "x") + "</row><row r=\"2\">"
                                                  '<c r="A2"><v>1</v></c>' + cell + "</row>"))], shared=shared),
               [OPEN])


def structure(R: Recorder):
    g = "structure"
    good = rows_xml(["sku", "length_cm", "width_cm", "height_cm"], ["A", 1, 2, 3], ["B", 4, 5, 6])
    R.case(g, "s_dimension_a1", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "A1"))]), [OPEN, ANALYSE])
    R.case(g, "s_dimension_small", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "A1:C2"))]), [OPEN, ANALYSE])
    R.case(g, "s_dimension_offset", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "B2:D3"))]), [OPEN, ANALYSE])
    R.case(g, "s_dimension_large", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "A1:XFD1048576"))]), FULL)
    R.case(g, "s_dimension_columns", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "A:C"))]), [OPEN, ANALYSE])
    R.case(g, "s_dimension_rows", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "1:2"))]), [OPEN, ANALYSE])
    R.case(g, "s_dimension_absolute", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "$A$1:$d$3"))]), FULL)
    R.case(g, "s_dimension_empty", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, ""))]), [OPEN, ANALYSE])
    R.case(g, "s_dimension_invalid", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "A1:B"))]), [OPEN])
    R.case(g, "s_dimension_words", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good, "nonsense!"))]), [OPEN])
    R.case(g, "s_no_dimension", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good))]), FULL)
    R.case(g, "s_rows_unnumbered", "m.xlsx",
           raw_xlsx([("S", None, sheet_xml(rows_xml(["sku", "length_cm", "width_cm", "height_cm"], [None, None],
                                                    ["A", 1, 2, 3], numbered=False)))]), FULL)
    sparse = ('<row r="3"><c r="B3" t="inlineStr"><is><t>sku</t></is></c><c r="D3" t="inlineStr"><is><t>length_cm</t>'
              '</is></c><c r="E3" t="inlineStr"><is><t>width_cm</t></is></c><c r="AA3" t="inlineStr"><is><t>height_cm'
              '</t></is></c></row><row r="7"><c r="B7" t="inlineStr"><is><t>A</t></is></c><c r="D7"><v>1</v></c>'
              '<c r="E7"><v>2</v></c><c r="AA7"><v>3</v></c><c r="AC7"><v>99</v></c></row>'
              '<row r="20"><c r="aa20"><v>6</v></c><c r="B20" t="inlineStr"><is><t>B</t></is></c><c><v>7</v></c>'
              '<c r="D20"><v>4</v></c><c><v>5</v></c></row>')
    R.case(g, "s_sparse", "m.xlsx", raw_xlsx([("S", None, sheet_xml(sparse))]), FULL)
    R.case(g, "s_sparse_with_dimension", "m.xlsx", raw_xlsx([("S", None, sheet_xml(sparse, "B3:AA20"))]), FULL)
    out_of_order = ('<row r="2">' + cells("sku", "length_cm", "width_cm", "height_cm") + '</row><row r="5">'
                    + cells("A", 1, 2, 3) + '</row><row r="4">' + cells("B", 1, 2, 3) + '</row><row r="5">'
                    + cells("C", 1, 2, 3) + '</row><row r="6.0">' + cells("D", 1, 2, 3) + "</row><row>"
                    + cells("E", 1, 2, 3) + "</row>")
    R.case(g, "s_rows_out_of_order", "m.xlsx", raw_xlsx([("S", None, sheet_xml(out_of_order))]), FULL)
    R.case(g, "s_row_number_invalid", "m.xlsx",
           raw_xlsx([("S", None, sheet_xml('<row r="1.5">' + cells("sku") + "</row>"))]), [OPEN])
    R.case(g, "s_only_header", "m.xlsx", raw_xlsx([("S", None, sheet_xml(rows_xml(["sku", "length_cm", "width_cm",
                                                                                 "height_cm"])))]), FULL)
    empty = sheet_xml("")
    R.case(g, "s_empty_and_good", "m.xlsx", raw_xlsx([("Empty", None, empty), ("Good", None, sheet_xml(good)),
                                                      ("Blank cells", None, sheet_xml(rows_xml([None, ""], [""])))]),
           FULL + [apply(sheet="Empty"), apply(sheet="Blank cells"), ANALYSE])
    R.case(g, "s_all_empty", "m.xlsx", raw_xlsx([("One", None, empty), ("Two", None, empty)]), [OPEN, {"op": "read"}])
    R.case(g, "s_all_hidden", "m.xlsx", raw_xlsx([("One", "hidden", sheet_xml(good)),
                                                  ("Two", "veryHidden", sheet_xml(good))]), [OPEN])
    R.case(g, "s_first_hidden", "m.xlsx",
           raw_xlsx([("Secret", "hidden", sheet_xml(good)), ("Plain", "visible", sheet_xml(rows_xml(["a", "b"], [1, 2]))),
                     ("Load", None, sheet_xml(good))]), FULL + [apply(sheet="Secret"), apply(sheet="Plain"), ANALYSE])
    R.case(g, "s_chartsheet", "m.xlsx",
           raw_xlsx([("Chart", None, sheet_xml(good)), ("Data", None, sheet_xml(good))], sheet_types={"Chart": "chartsheet"}),
           [OPEN, ANALYSE])
    chart = (f'<?xml version="1.0"?>\n<chartsheet xmlns="{MAIN}"><sheetViews><sheetView workbookViewId="0"/>'
             "</sheetViews></chartsheet>")
    no_rels = ('<?xml version="1.0"?>\n<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/'
               'relationships"></Relationships>')
    R.case(g, "s_chartsheet_with_relations", "m.xlsx",
           raw_xlsx([("Chart", None, chart), ("Data", None, sheet_xml(good))], sheet_types={"Chart": "chartsheet"},
                    replace={"xl/worksheets/_rels/sheet1.xml.rels": no_rels}), [OPEN, ANALYSE])
    R.case(g, "s_no_content_types", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good))], drop=("[Content_Types].xml",)),
           [OPEN])
    R.case(g, "s_no_workbook_type", "m.xlsx",
           raw_xlsx([("S", None, sheet_xml(good))], workbook_ct="application/xml"), [OPEN])
    R.case(g, "s_macro_workbook", "m.xlsm",
           raw_xlsx([("S", None, sheet_xml(good))], workbook_ct="application/vnd.ms-excel.sheet.macroEnabled.main+xml"),
           FULL)
    R.case(g, "s_no_workbook_part", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good))], drop=("xl/workbook.xml",)), [OPEN])
    R.case(g, "s_no_workbook_rels", "m.xlsx",
           raw_xlsx([("S", None, sheet_xml(good))], drop=("xl/_rels/workbook.xml.rels",)), [OPEN])
    R.case(g, "s_missing_sheet_part", "m.xlsx",
           raw_xlsx([("Gone", None, sheet_xml(good)), ("Here", None, sheet_xml(good))], drop=("xl/worksheets/sheet1.xml",)),
           [OPEN, ANALYSE])
    R.case(g, "s_only_sheet_missing", "m.xlsx",
           raw_xlsx([("Gone", None, sheet_xml(good))], drop=("xl/worksheets/sheet1.xml",)), [OPEN])
    R.case(g, "s_no_shared_strings_part", "m.xlsx",
           raw_xlsx([("S", None, sheet_xml(good))], shared="<sst/>", drop=("xl/sharedStrings.xml",)), [OPEN])
    wb = (f'<?xml version="1.0"?>\n<workbook xmlns="{MAIN}" xmlns:r="{REL}"><sheets>'
          '<sheet name="S" sheetId="1" r:id="rId9"/></sheets></workbook>')
    R.case(g, "s_unknown_relation", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good))], replace={"xl/workbook.xml": wb}),
           [OPEN])
    wb = (f'<?xml version="1.0"?>\n<workbook xmlns="{MAIN}" xmlns:r="{REL}"><sheets>'
          '<sheet name="No id" sheetId="1"/><sheet name="S" sheetId="2" r:id="rId1"/></sheets></workbook>')
    R.case(g, "s_sheet_without_id", "m.xlsx", raw_xlsx([("S", None, sheet_xml(good))], replace={"xl/workbook.xml": wb}),
           [OPEN, ANALYSE])
    rels = ('<?xml version="1.0"?>\n<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
            f'<Relationship Id="rId1" Type="{REL}/worksheet" Target="/xl/worksheets/../worksheets/./sheet1.xml"/>'
            f'<Relationship Id="rId2" Type="{REL}/hyperlink" Target="http://example.com" TargetMode="External"/>'
            "</Relationships>")
    R.case(g, "s_absolute_target", "m.xlsx",
           raw_xlsx([("S", None, sheet_xml(good))], replace={"xl/_rels/workbook.xml.rels": rels}), [OPEN])
    rels = rels.replace("/xl/worksheets/../worksheets/./sheet1.xml", "worksheets/../worksheets/./sheet1.xml")
    R.case(g, "s_relative_target", "m.xlsx",
           raw_xlsx([("S", None, sheet_xml(good))], replace={"xl/_rels/workbook.xml.rels": rels}), [OPEN, ANALYSE])
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("hello.txt", "not a workbook, but a zip archive")
    R.case(g, "s_other_zip", "m.xlsx", buf.getvalue(), [OPEN])
    R.case(g, "s_other_zip_no_extension", "archive", buf.getvalue(), [OPEN])
    R.case(g, "s_other_zip_as_csv", "archive.csv", buf.getvalue(), [OPEN])
    whole = xlsx([HEADER] + ROWS)
    R.case(g, "s_truncated", "m.xlsx", whole[:len(whole) // 2], [OPEN])
    R.case(g, "s_xlsx_named_xls", "m.xls", whole, [OPEN, ANALYSE])
    R.case(g, "s_xlsx_named_txt", "m.txt", whole, [OPEN, ANALYSE])
    R.case(g, "s_xlsx_named_csv", "m.csv", whole, [OPEN])
    R.case(g, "s_xlsx_no_name", "", whole, [OPEN, ANALYSE, commit()])
    R.case(g, "s_xlsx_upper_name", "M.XLSX", whole, [OPEN, ANALYSE])
    R.case(g, "s_garbage_named_xlsm", "m.xlsm", b"PK\x03\x04 but nothing else", [OPEN])
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        z.writestr("xl/big.bin", bytes(I.MAX_UNZIPPED + 1))
    R.case(g, "s_too_large_unzipped", "m.xlsx", buf.getvalue(), [OPEN])
    strict = sheet_xml(good).replace(MAIN, "http://purl.oclc.org/ooxml/spreadsheetml/main")
    R.case(g, "s_other_namespace", "m.xlsx", raw_xlsx([("S", None, strict)]), [OPEN])


def legacy(R: Recorder):
    import xlwt
    g = "xls"
    date = xlwt.easyxf(num_format_str="YYYY-MM-DD")
    bold = xlwt.easyxf("font: bold on")
    H = ["sku", "length_cm", "width_cm", "height_cm", "value", "note"]
    values = [("int", 24), ("float", 24.5), ("big", 1e15), ("bigger", 1.5e20), ("below", 999999999999999.0),
              ("tiny", 1e-7), ("negative", -3), ("true", True), ("false", False), ("text", "  padded  "),
              ("unicode", "Größe 日本語 ñ"), ("date", (dt.datetime(2024, 1, 15, 12, 0), date)),
              ("date_only", (dt.date(2024, 2, 29), date)), ("formula", xlwt.Formula("1+2")),
              ("formula_text", xlwt.Formula('"a"&"b"')), ("blank_styled", ("", bold)), ("number_text", "1.234,5"),
              ("long", "x" * 300), ("third", 1 / 3)]
    rows = [H] + [[name, 10, 20, 30, v, "n"] for name, v in values]

    def tweak(wb):
        ws = wb.get_sheet(0)
        ws.write_merge(len(rows), len(rows), 1, 2, 7)
        ws.write(len(rows), 0, "merged")
        ws.write(len(rows), 3, 30)
        ws.write(len(rows) + 3, 0, "after gap")
        ws.write(len(rows) + 3, 1, 1)
        ws.write(len(rows) + 3, 2, 2)
        ws.write(len(rows) + 3, 3, 3)
        ws.write(len(rows) + 3, 9, "far right")
    R.case(g, "x_types", "old.xls", xls(rows, tweak=tweak),
           [OPEN, ANALYSE, apply(mapping={"quantity": "value"}), ANALYSE, commit(True),
            apply(mapping={"quantity": None, "name": "value"}), ANALYSE, commit(True)])

    def hide(wb):
        wb.get_sheet(0).visibility = 1
        wb.get_sheet(3).visibility = 2
    sheets = {"Hidden": [H, ["h", 1, 2, 3]], "Notes": [["Just a note"], ["more"]],
              "Load": [["sku", "Length (in)", "Width (in)", "Height (in)", "Weight (lb)"], ["L", 10, 20, 30, 5]],
              "Very hidden": [H], "Empty": []}
    R.case(g, "x_sheets", "book.xls", xls(None, sheets=sheets, tweak=hide),
           FULL + [apply(sheet="Notes"), ANALYSE, apply(sheet="Hidden"), apply(sheet="Empty"), apply(sheet="Load"),
                   ANALYSE])

    def hide_all(wb):
        wb.get_sheet(0).visibility = 1
    R.case(g, "x_all_hidden", "book.xls", xls([H], tweak=hide_all), [OPEN])
    R.case(g, "x_empty_sheet", "book.xls", xls([]), [OPEN, {"op": "read"}])
    R.case(g, "x_title_and_blank_rows", "book.xls",
           xls([[], ["", ""], ["sku", "length_cm", "width_cm", "height_cm"], [], ["A", 1, 2, 3]]), FULL)
    data = xls([["sku", "length_cm", "width_cm", "height_cm"], ["A", 1, 2, 3]])
    R.case(g, "x_named_dat", "book.dat", data, [OPEN, ANALYSE])
    R.case(g, "x_no_name", "", data, [OPEN, ANALYSE, commit()])
    R.case(g, "x_named_csv", "book.csv", data, [OPEN, ANALYSE])
    R.case(g, "x_named_xlsx", "book.xlsx", data, [OPEN])
    R.case(g, "x_upper_name", "BOOK.XLS", data, [OPEN, ANALYSE])
    R.case(g, "x_garbage", "book.xls", b"not a workbook", [OPEN])
    R.case(g, "x_one_byte", "book.xls", b"x", [OPEN])
    R.case(g, "x_garbage_quotes", "book.xls", b"it's\t\"\\\x00\xff\n\r more", [OPEN])
    R.case(g, "x_garbage_single_quote", "book.xls", b"it's ok", [OPEN])
    name = "Workbook".encode("utf-16-le")
    assert data.count(name) == 1
    R.case(g, "x_no_workbook_stream", "book.xls", data.replace(name, "Wordbook".encode("utf-16-le")), [OPEN])


def text_files(R: Recorder):
    g = "csv"
    table = "sku,name,length_cm,width_cm,height_cm,weight_kg\nA,Tür – groß,1,2,3,4\nB,\"Käse, alt\",5,6,7,8\n"
    R.case(g, "v_utf8", "m.csv", csvb(table), FULL)
    R.case(g, "v_utf8_bom", "m.csv", csvb(table, "utf-8-sig"), FULL)
    R.case(g, "v_utf16_bom", "m.csv", csvb(table, "utf-16"), FULL)
    R.case(g, "v_utf16_be_bom", "m.csv", b"\xfe\xff" + csvb(table, "utf-16-be"), FULL)
    R.case(g, "v_utf16_le_no_bom", "m.csv", csvb(table, "utf-16-le"), [OPEN])
    R.case(g, "v_utf16_odd_length", "m.csv", csvb(table, "utf-16") + b"\x41", [OPEN, ANALYSE])
    R.case(g, "v_bom_only", "m.csv", b"\xef\xbb\xbf", [OPEN])
    R.case(g, "v_utf16_bom_only", "m.csv", b"\xff\xfe", [OPEN])
    R.case(g, "v_cp1252", "m.csv", "sku;name;length_cm;width_cm;height_cm\nA;Tür – 5 € “x”;1,5;2;3\n".encode("cp1252"),
           FULL)
    R.case(g, "v_cp1252_undefined_byte", "m.csv", b"sku,length_cm,width_cm,height_cm\nA\x81\xe9,1,2,3\n", [OPEN])
    R.case(g, "v_latin1_bytes", "m.csv", b"sku,name,length_cm,width_cm,height_cm\n\xc5ngstr\xf6m,caf\xe9,1,2,3\n", FULL)
    R.case(g, "v_nul", "m.csv", b"sku,length_cm\nA\x00,1\n", [OPEN])
    R.case(g, "v_tabs", "m.tsv", csvb("sku\tname\tlength_cm\twidth_cm\theight_cm\nA\tone, two\t1\t2\t3\n"), FULL)
    R.case(g, "v_pipes", "m.txt", csvb("sku|name|length_cm|width_cm|height_cm\nA|one, two|1|2|3\nB|x|4|5|6\n"), FULL)
    R.case(g, "v_semicolon_quotes", "m.csv",
           csvb('sku;name;length_cm;width_cm;height_cm\n"A;1";"say ""hi""";1,5;2;3\n"B";"two\nlines";4;5;6\n'), FULL)
    R.case(g, "v_crlf", "m.csv", csvb("sku,length_cm,width_cm,height_cm\r\nA,1,2,3\r\n\r\nB,4,5,6\r\n"), FULL)
    R.case(g, "v_bare_cr", "m.csv", csvb("sku,length_cm,width_cm,height_cm\rA,1,2,3\rB,4,5,6\r"), [OPEN])
    R.case(g, "v_no_final_newline", "m.csv", csvb("sku,length_cm,width_cm,height_cm\nA,1,2,3"), FULL)
    R.case(g, "v_spaces_after_commas", "m.csv", csvb('sku, length_cm, width_cm, height_cm\nA, 1, 2, 3\n"B, b", 4, 5, 6\n'),
           FULL)
    R.case(g, "v_single_column", "m.csv", csvb("sku\nA\nB\n"), FULL)
    R.case(g, "v_single_quotes", "m.csv", csvb("sku,name,length_cm,width_cm,height_cm\n'A','x, y',1,2,3\n'B','z',4,5,6\n"),
           FULL)
    R.case(g, "v_whitespace_only", "m.csv", csvb(" \t \n \n"), [OPEN])
    R.case(g, "v_only_commas", "m.csv", csvb(",,,\n,,\n"), [OPEN])
    R.case(g, "v_no_name", "", csvb(table), FULL)
    R.case(g, "v_unknown_extension", "m.dat", csvb(table), [OPEN])
    R.case(g, "v_upper_extension", "M.CSV", csvb(table), [OPEN, ANALYSE])
    R.case(g, "v_ragged_delimiters", "m.csv",
           csvb("sku;length_cm;width_cm;height_cm\nA;1,5;2,5;3,5\nB;1;2;3\nC;1,0;2;3\nD;4;5;6\n"), FULL)
    R.case(g, "v_mixed_delimiters", "m.csv", csvb("a,b;c|d\te\n1,2;3|4\t5\n6,7;8|9\t0\n"), [OPEN])
    R.case(g, "v_quoted_multiline_numbers", "m.csv",
           csvb('sku,length_cm,width_cm,height_cm,note\nA,1,2,3,"line one\nline two\n\nline four"\nB,,2,3,x\n'), FULL)
    long_field = "x" * 131073
    R.case(g, "v_field_too_long", "m.csv", {"repeat": ["sku,length_cm\n", "A," + long_field + "\n", 1]}, [OPEN])
    R.case(g, "v_numbers_as_text", "m.csv",
           csvb('sku;qty;length_cm;width_cm;height_cm;weight_kg\nA;"1 000";"1.234,5";12,5;1e2;"1,234.5"\n'
                'B;+3;1_0;٣;" 7 ";.5\nC;0x10;1e;--1;1,2,3;inf\nD;nan;1.;-0;1 2;1\u00a0000,5\nE;1e400;5;5;5;-1\n'), FULL)


def validation(R: Recorder):
    g = "validation"
    head = "sku,qty,length_cm,width_cm,height_cm,weight_kg"
    R.case(g, "r_numbers", "m.csv",
           csvb(head + ",stackable,max stack,max load (kg),priority,stop,fragile,floor only,upright\n"
                "OK,1,10,10,10,1,yes,2,5,3,1,no,no,no\n"
                "ZERO-LEN,1,0,10,10,1,,,,,,,,\n"
                "NEG-WT,1,10,10,10,-1,,,,,,,,\n"
                "NEG-QTY,-1,10,10,10,1,,,,,,,,\n"
                "NO-QTY,,10,10,10,1,,,,,,,,\n"
                "ZERO-QTY,0,10,10,10,1,,,,,,,,\n"
                "BIG-QTY,100001,10,10,10,1,,,,,,,,\n"
                "HUGE-QTY,1e17,10,10,10,1,,,,,,,,\n"
                "VAST-QTY,1e30,10,10,10,1,,,,,,,,\n"
                "VAST-ALL,123456789012345678901234567890,1e300,1e-300,10,1e300,yes,1e25,1e300,1e25,1e25,,,\n"
                "HEAVY,1,10,10,10,100001,,,,,,,,\n"
                "LONG,1,3000.5,10,10,1,,,,,,,,\n"
                "LONG-OK,1,3000,10,10,1,,,,,,,,\n"
                "LAYER-FRACTION,1,10,10,10,1,yes,1.5,,,,,,\n"
                "LAYER-ZERO,1,10,10,10,1,yes,0,,,,,,\n"
                "LOAD-NEG,1,10,10,10,1,yes,,-5,,,,,\n"
                "PRIO-FRACTION,1,10,10,10,1,,,,1.5,,,,\n"
                "PRIO-NEG,1,10,10,10,1,,,,-4,,,,\n"
                "STOP-ZERO,1,10,10,10,1,,,,,0,,,\n"
                "STOP-FRACTION,1,10,10,10,1,,,,,2.5,,,\n"
                "FLAGS,1,10,10,10,1,x,,,,,ON,T,1\n"
                "FLAGS-OFF,1,10,10,10,1,off,,,,,F,0,N\n"
                "BAD-FLAGS,1,10,10,10,1,perhaps,,,,,sometimes,??,ja\n"
                "NOT-STACKABLE,1,10,10,10,1,no,3,50,,,,,\n"
                "MANY,x,y,-1,,z,q,w,e,r,t,u,i,o\n"
                "NO-WEIGHT,1,10,10,10,,,,,,,,,\n"
                "ZERO-WEIGHT,1,10,10,10,0,,,,,,,,\n"
                "ZERO-WEIGHT-TEXT,1,10,10,10,0.0,,,,,,,,\n"
                ",1,10,10,10,1,,,,,,,,\n"
                "LONG-TEXT-" + "é" * 100 + ",1," + "9" * 50 + "x,10,10,1,,,,,,,,\n"), FULL)
    R.case(g, "r_words", "m.csv",
           csvb("sku,length_cm,width_cm,height_cm,freight type,rotation,upright only\n"
                + "".join(f"T-{w},10,10,10,{w.upper()},,\n" for w in I._TYPE_WORDS)
                + "".join(f"R-{w},10,10,10,,{w.title()},\n" for w in I._ROTATION_WORDS)
                + "".join(f"RU-{w},10,10,10,,{w},yes\n" for w in ("any", "upright", "fixed", "", "sideways"))
                + "BAD-TYPE,10,10,10,barrel,,\nBAD-ROT,10,10,10,,diagonal,\nLONGISH,200,10,10,,,\n"
                  "LONG-CARTON,200,10,10,carton,,\nBAD-UPRIGHT,10,10,10,,any,si\n"), FULL)
    R.case(g, "r_names", "m.csv",
           csvb("sku,name,description,length_cm,width_cm,height_cm,destination,order number,category,handling\n"
                "A,Name,Desc,1,2,3,D,O,C,H\nB,,Desc only,1,2,3,,,,\nC,,,1,2,3,,,,\n,,,1,2,3,,,,\n,N,,1,2,3,,,,\n"
                + "S" * 70 + "," + "n" * 310 + "," + "d" * 2010 + ",1,2,3," + "t" * 130 + "," + "o" * 70 + ","
                + "c" * 130 + "," + "h" * 2010 + "\n"
                "  spaced  ,  name  ,,1,2,3, dest ,,,\n"), FULL)
    R.case(g, "r_duplicates", "m.csv",
           csvb("sku,length_cm,width_cm,height_cm,destination,order number,stop,pallet label\n"
                "A,10,10,10,X,O1,1,\nA,10,10,10,X,O1,1,\na,10,10,10,x,o1,1,\nA,10,10,10,X,O1,2,\nA,10,10,10,Y,O1,1,\n"
                "A,10,10,10,X,O2,1,\nA,10,10,10,X,O1,1,P1\nA,10,10,10,X,O1,1,p1\nA,30,20,10,X,O9,,\nA,10,20,30,X,O8,,\n"
                "A,10,20,30.00001,X,O7,,\nB,,10,10,X,O1,1,\nB,5,5,5,X,O1,1,\nB,5,5,5,X,O1,1,\n,5,5,5,X,O1,1,\n"
                ",5,5,5,X,O1,1,\n"), FULL)
    many = "sku,length_cm,width_cm,height_cm\n" + "".join(f"S{i},{'' if i % 3 else 5},x,1\n" for i in range(2100))
    R.case(g, "r_many_rows_truncated", "m.csv", csvb(many), [BRIEF, {"op": "digest"}, commit(), commit(True)])
    R.case(g, "r_many_issues", "m.csv",
           csvb("sku,length_cm,width_cm,height_cm\n" + "".join(f"S{i},{'' if i % 3 else 5},x,1\n" for i in range(300))),
           [OPEN, ANALYSE, commit()])
    R.case(g, "r_one_invalid", "m.csv", csvb("sku,length_cm,width_cm,height_cm\nA,1,2,3\nB,x,2,3\n"),
           [OPEN, ANALYSE, commit(), commit(True)])
    R.case(g, "r_all_invalid", "m.csv", csvb("sku,length_cm,width_cm,height_cm\nA,x,2,3\nB,x,2,3\n"),
           [OPEN, ANALYSE, commit(), commit(True)])
    R.case(g, "r_needs_everything", "m.csv", csvb("sku,weight\nA,1\n"),
           [OPEN, ANALYSE, commit(), apply(mapping={"length": "sku"}), ANALYSE, commit()])
    R.case(g, "r_needs_mapping_and_weight", "m.csv", csvb("sku,weight,length_cm\nA,1,2\n"), [OPEN, ANALYSE, commit()])
    R.case(g, "r_needs_mapping", "m.csv", csvb("sku,length_cm\nA,1\n"), [OPEN, ANALYSE, commit()])
    R.case(g, "r_blocking_weight_units", "m.csv",
           csvb("sku,length_cm,width_cm,height_cm,weight (lb),max load (kg)\nA,1,2,3,4,5\n"),
           [OPEN, ANALYSE, commit(), commit(True), apply(weight_unit="kg"), ANALYSE, commit()])
    sizes = ["", "W 4 x H 5 in", "H 80 in", "big", "L 10 x W 5 x projection 3 in", "1 x 2 x 3 x 4",
             "W 33 x D 24 x H 34.5 in", "W 18 x D 24 x H 96 in", "L 4.63 x W 2.5 x H 2.5 in (web: build.com)",
             "W 12 x D 3 x L 40 in", "W 48 x D 6 x H 6 in rolled (roll dia. est.)", "120 x 80 x 100 cm", "48 x 40 x 50",
             '48" x 40" x 50"', "48 in x 40 cm x 50", "0 x 1 x 2", "-1 x 2 x 3", "W 1 x W 2 x H 3", "1 x 2 x H 3",
             "10 × 20 × 30 mm", "10*20*30", "10 BY 20 by 30 ft.", "1,5 x 2,5 x 3,5 m", "L 1 x W 2 x H 3 in. approx",
             "H 3 x L 1 x W 2 x D 4", "D 4 x W 2 x L 1", "W 1 x D 2 x Q 3", "(only a note)", "1 x 2 x 3 (a) (b) extra",
             "W. 1 x D. 2 x H. 3", "Width 1 x Depth 2 x Height 3", "long 5 x wide 2 x tall 1 feet",
             "deep 2 x wide 3 x high 4 inches", "3000.5 x 1 x 1", "1x2x3", "1 x 2 x", "x", "W1xD2xH3cm",
             "1 inch x 2 foot x 3", "1 x 2 x 3 mm thick", "abc x def x ghi x " + "j" * 80, "٣ x ٤ x ٥ cm",
             "1.2.3 x 4 x 5", "1 x 2\nx 3"]
    text = "sku,size,weight_kg\n" + "".join(f'S{i},"{s.replace(chr(34), chr(34) * 2)}",1\n' for i, s in enumerate(sizes))
    R.case(g, "r_sizes", "m.csv", csvb(text), FULL + [apply(length_unit="cm"), ANALYSE, commit(True)])


def pallets(R: Recorder):
    g = "pallets"
    head = ("order,line,sku,qty,qty packed,qty remaining,packing status,length_cm,width_cm,height_cm,weight_kg,pallet,"
            "barcode,pallet status")
    R.case(g, "p_manifest", "m.csv",
           csvb(head + "\n"
                "SO-1,1,A,24,8,,,10,10,10,1,PLT-001,BC-1,\n"
                "SO-1,1,A,24,8,,,10,10,10,1,PLT-002,BC-2,\n"
                "SO-1,1,A,24,8,,,10,10,10,1,plt-001,BC-1,\n"
                "SO-1,2,B,30,10,,,10,10,10,,PLT-002,BC-1,\n"
                "SO-1,2,B,30,10,,,10,10,10,2,PLT-004,,\n"
                "SO-1,2,B,30,11,,,10,10,10,2,PLT-005,,\n"
                "SO-2,1,C,20,0,,,10,10,10,1,PLT 006,,\n"
                "SO-2,2,D,12,12,,,10,10,10,1,PLT-007,,\n"
                "SO-2,3,E,5,5,,,10,10,10,1,PLT-008,,complete\n"
                "SO-2,4,F,5,2,,,10,10,10,1,PLT-008,,open\n"
                "SO-2,5,G,5,5,,,10,10,10,1,PLT-009,,done\n"
                "SO-2,6,H,5,1,,,10,10,10,1,PLT-010,,ready\n"
                "SO-2,7,I,6,6,,,10,10,10,1,PLT-011,,in progress\n"
                "SO-2,8,J,6,6,,,10,10,10,1,PLT-012,,maybe\n"
                ",9,K,6,6,,,10,10,10,1,  PLT   013  ,,\n"
                ",9,K,8,2,,,10,10,10,1,PLT 013,,\n"
                ",9,K,8,1,,,10,10,10,1,,,\n"), FULL)
    R.case(g, "p_progress", "m.csv",
           csvb("sku,qty,qty packed,qty remaining,packing status,length_cm,width_cm,height_cm,pallet\n"
                "A,10,4,6,,1,1,1,\nB,10,4,5,,1,1,1,\nC,10,11,,,1,1,1,\nD,10,,4,,1,1,1,\nE,10,,11,,1,1,1,\n"
                "F,10,,,packed,1,1,1,\nG,10,,,In Packing,1,1,1,\nH,10,,,,1,1,1,P1\nI,10,,,,1,1,1,\n"
                "J,10,3,,Packed,1,1,1,\nK,10,10,,packed,1,1,1,P1\nL,10,,,shipped,1,1,1,\nM,10,1.5,,,1,1,1,\n"
                "N,10,-1,,,1,1,1,\nO,10,,x,,1,1,1,\nP,,3,,,1,1,1,\nQ,0,,,packed,1,1,1,P2\nR,10,0,,open,1,1,1,P3\n"
                "S,10,,10,COMPLETE,1,1,1,P4\nT,10,,0,,1,1,1,P5\nU,10,10,,,1,1,1,P5\nV,10,2,3,packed,1,1,1,\n"
                + "".join(f"W{i},1,,,{w},1,1,1,\n" for i, w in enumerate(sorted(I._PACKED_WORDS | I._PACKING_WORDS)))),
           FULL)
    R.case(g, "p_grouped_over_packed", "m.csv",
           csvb("order number,order line,sku,quantity,quantity packed,length_cm,width_cm,height_cm,pallet label\n"
                "SO-1,1,A,10,6,1,1,1,P1\nSO-1,1,A,10,6,1,1,1,P2\nSO-1,1,A,12,6,1,1,1,P3\nSO-1,1,A,12,1,1,1,1,P4\n"
                ",2,B,5,5,1,1,1,P1\n,2,B,5,1,1,1,1,P2\nSO-1,1,a,10,0,1,1,1,P9\nSO-2,,C,5,5,1,1,1,\nSO-2,,C,5,5,1,1,1,\n"
                "so-1,1,A,10,,1,1,1,P5\nSO-3,1,D,4,,1,1,1,P6\nSO-3,1,D,4,,1,1,1,P7\nSO-3,2,E,4,2,1,1,1,\n"
                "SO-3,2,E,4,2,x,1,1,P8\nSO-3,2,E,4,2,1,1,1,P8\n"), FULL)
    R.case(g, "p_grouped_status", "m.csv",
           csvb("order number,order line,sku,quantity,quantity packed,qty remaining,status,length_cm,width_cm,height_cm,"
                "pallet label\nSO-1,1,A,10,4,5,packed,1,1,1,P1\nSO-1,1,A,10,3,,packed,1,1,1,P2\n"
                "SO-1,2,B,10,,,packed,1,1,1,P2\nSO-1,3,C,10,,,,1,1,1,P2\n"), FULL)
    rows = [["Order", "Line", "SKU", "Description", "Qty ordered", "Qty packed", "Length (in)", "Width (in)",
             "Height (in)", "Weight (lb)", "Pallet ID", "Pallet barcode", "Destination"],
            ["SO-1", 1, "A-100", "Carton A", 24, 8, 24, 16, 12, 20, "PLT-001", "000123", "Columbus, OH"],
            ["SO-1", 1, "A-100", "Carton A", 24, 16, 24, 16, 12, 20, "PLT-002", 124, "Columbus, OH"],
            ["SO-1", 2.0, "B-200", "Carton B", 30, 30, 20, 12, 10, None, "PLT-002", 124.0, "Columbus, OH"]]
    R.case(g, "p_manifest_xlsx", "m.xlsx", xlsx(rows), FULL)
    many = ("sku,qty,qty packed,length_cm,width_cm,height_cm,pallet\n"
            + "".join(f"S{i},5,0,1,1,1,P{i}\n" for i in range(70)))
    R.case(g, "p_many_notes", "m.csv", csvb(many), [OPEN, commit()])


def applying(R: Recorder):
    g = "apply"
    data = xlsx([["Artikel", "Lang", "Breit", "Hoch", "Stk", "Gewicht", "Bemerkung"], ["X1", 100, 50, 40, 7, 3, "a"],
                 ["X2", "", 50, 40, 1, "", "b"], ["X3", 10, 20, 30, 2, 5, "c"]],
                extra_sheets={"Zwei": [["sku", "length (in)", "width (in)", "height (in)"], ["Z", 1, 2, 3], ["Y", "", 2, 3]]})
    full = {"sku": "Artikel", "length": "Lang", "width": "Breit", "height": "Hoch", "quantity": "Stk",
            "weight": "Gewicht", "handling": "Bemerkung"}
    R.case(g, "a_everything", "m.xlsx", data, [
        OPEN, ANALYSE, apply(sheet="Freight"), apply(sheet=None, mapping=None, overrides=None), ANALYSE,
        apply(mapping=full, length_unit="mm", weight_unit="lb"), ANALYSE, commit(), commit(True),
        apply(overrides={"3": {"length": " 15 ", "weight": 2.5, "quantity": 4, "colour": "red", "stackable": False,
                               "fragile": True, "handling": None},
                         "x": {"length": "1"}, "4.0": {"length": "1"}, " 4 ": {"width": "0"}, "99": {"length": "1"},
                         "5": None, "1_0": {"length": "3"}}), ANALYSE, commit(), commit(True),
        apply(sheet="Zwei"), ANALYSE, commit(), apply(overrides={"3": {"length": "9"}}), ANALYSE, commit(),
        apply(sheet="Freight"), ANALYSE, apply(mapping={"length": 5}), apply(mapping={"length": "Lang", "nope": "Lang"}),
        apply(mapping={"length": None, "width": ""}), ANALYSE, apply(sheet=5), apply(overrides={}), ANALYSE])


def limits(R: Recorder):
    g = "limits"
    R.case(g, "l_too_many_rows", "m.csv", {"repeat": ["sku,length_cm,width_cm,height_cm\n", "A,1,1,1\n", 20001]},
           [OPEN])
    R.case(g, "l_most_rows", "m.csv", {"repeat": ["sku,length_cm,width_cm,height_cm\n", "A,1,1,1\n", 20000]},
           [BRIEF, {"op": "digest"}])
    R.case(g, "l_file_too_large", "big.csv", {"zeros": I.MAX_FILE_BYTES + 1}, [OPEN])
    R.case(g, "l_file_at_limit", "big.csv", {"zeros": I.MAX_FILE_BYTES}, [OPEN])
    R.case(g, "l_too_many_rows_xlsx", "m.xlsx",
           raw_xlsx([("S", None, sheet_xml(rows_xml(["sku"]) + "".join(f'<row r="{i}"><c><v>1</v></c></row>'
                                                                       for i in range(2, 20003))))]), [OPEN])


# ------------------------------------------------------------------------------ functions
def functions() -> dict:
    out = {}
    out["constants"] = {
        "LENGTH_TO_CM": I.LENGTH_TO_CM, "WEIGHT_TO_KG": I.WEIGHT_TO_KG, "MAX_ROWS": I.MAX_ROWS,
        "MAX_ROWS_SHOWN": I.MAX_ROWS_SHOWN, "MAX_ISSUES": I.MAX_ISSUES, "MAX_FILE_BYTES": I.MAX_FILE_BYTES,
        "MAX_UNZIPPED": I.MAX_UNZIPPED, "FIELDS": I.FIELDS, "FIELD_KEYS": I.FIELD_KEYS,
        "LENGTH_FIELDS": list(I.LENGTH_FIELDS), "WEIGHT_FIELDS": list(I.WEIGHT_FIELDS), "ALIAS_TABLE": I._ALIAS_TABLE,
        "TYPE_WORDS": I._TYPE_WORDS, "ROTATION_WORDS": I._ROTATION_WORDS, "PACKED_WORDS": sorted(I._PACKED_WORDS),
        "PACKING_WORDS": sorted(I._PACKING_WORDS), "LENGTH_WORDS": I._LENGTH_WORDS, "WEIGHT_WORDS": I._WEIGHT_WORDS,
        "SIZE_LABELS": I._SIZE_LABELS, "SIZE_UNITS": I._SIZE_UNITS, "TEMPLATE_COLUMNS": I.TEMPLATE_COLUMNS,
        "EXAMPLE_ROWS": I.EXAMPLE_ROWS,
    }
    sizes = ["", None, "   ", "W 33 x D 24 x H 34.5 in", "W 18 x D 24 x H 96 in", "L 4.63 x W 2.5 x H 2.5 in (web: build.com)",
             "W 12 x D 3 x L 40 in", "W 48 x D 6 x H 6 in rolled (roll dia. est.)", "120 x 80 x 100 cm", "48 x 40 x 50",
             '48" x 40" x 50"', "W 4 x H 5 in", "H 80 in", "big", "L 10 x W 5 x projection 3 in", "1 x 2 x 3 x 4",
             "48 in x 40 cm x 50", "0 x 1 x 2", "-1 x 2 x 3", "W 1 x W 2 x H 3", "1 x 2 x H 3", "10 × 20 × 30 mm",
             "10*20*30", "10 BY 20 by 30 ft.", "1,5 x 2,5 x 3,5 m", "L 1 x W 2 x H 3 in. approx", "H 3 x L 1 x W 2 x D 4",
             "D 4 x W 2 x L 1", "W 1 x D 2 x Q 3", "(only a note)", "1 x 2 x 3 (a) (b) extra", "W. 1 x D. 2 x H. 3",
             "Width 1 x Depth 2 x Height 3", "long 5 x wide 2 x tall 1 feet", "deep 2 x wide 3 x high 4 inches",
             "1x2x3", "1 x 2 x", "x", "W1xD2xH3cm", "1 inch x 2 foot x 3", "1 x 2 x 3 mm thick",
             "abc x def x ghi x " + "j" * 80, "٣ x ٤ x ٥ cm", "1.2.3 x 4 x 5", "1 x 2\nx 3", "1\u00a0x\u20092\u3000x 3",
             "1 by2 by 3", "boxy 1 x 2 x 3", "W 2 x D 2 x H 2 x 5", "L 5 x W 9 x H 1", "W 5 x D 5 x H 1", "1 x 2 x 3 in in",
             "1 X 2 X 3 IN", "1 x 2 x 3 Ft", "1e3 x 2 x 3", "1 x 2 x 3,", ".5 x 1 x 2", "5. x 1 x 2", "W 5 . x D 1 x H 2",
             "1 x 2 x 3 \" high", "1' x 2' x 3'", "1 ft x 2 ft x 3 ft", "1 x 2 x 3 (", "((1)) x 2 x 3", "1 x 2 x 3 in.",
             "W -1 x D 2 x H 3", "9" * 400 + " x 1 x 1", "h 1 x l 2 x w 3 M", "1  x  2  x  3   cm   net", "1 m x 2 m x 3 mm"]
    out["parse_size"] = [{"text": s, "result": jsonable(I.parse_size(s))} for s in sizes]
    column_sets = []
    for key, aliases in I._ALIAS_TABLE.items():
        for alias in aliases + [key.replace("_", " ")]:
            for form in (alias, alias.upper(), "  " + alias.title().replace(" ", "_") + " ", alias + " (cm)",
                         alias + " [kg]", alias.replace(" ", "-") + " in", alias + ":", "# " + alias + ".",
                         alias.replace(" ", "/")):
                column_sets.append([form])
    column_sets += [
        I.TEMPLATE_COLUMNS, HEADER,
        ["Item No", "Product Name", "Qty", "L (cm)", "W (cm)", "H (cm)", "Gross Weight (kg)", "Can Stack", "Max Layers",
         "This Side Up", "Ship To", "PO Number", "Class", "Remarks"],
        ["length", "Length", "LENGTH", "length (cm)", "length_cm", "Length cm"],
        ["stack height", "max stack height", "max stacking height", "max stack"],
        ["type", "category", "freight type", "class"], ["sku", "id", "item", "item id", "name", "product"],
        ["Length (in)", "Length (cm)", "Length"], ["depth", "long", "l"], ["m", "kg", "lb", "in", "cm"],
        ["weight (kg)", "kg", "mass", "wt"], ["Größe", "Länge", "LÄNGE (cm)", "İstanbul", "ΣΟΦΟΣ"],
        ["a\tb", "a  b", "a\u00a0b", "length\u2003cm", "length\x1fcm"], ["size", "dimensions (in)", "l x w x h"],
        ["pallet", "plt", "pallet id", "pallet status", "pallet barcode", "barcode", "status"],
        ["qty", "qty packed", "qty remaining", "qty open", "to pack"], ["line", "order", "order line", "po line", "po"],
        ["floor", "floor only", "upright", "upright only", "rotation", "rotate", "rotatable"], [], [""],
        ["(cm)", "[in]", "length (cm) (2)", "length [cm] (in)", "inches", "cm length", "length in cm", "m length"],
        ["Unit Wt. (lbs)", "Wt.", "weight_lbs", "pounds", "WEIGHT/LB", "weight-kg"],
        ["Column 1", "Column 2"], ["length_", "_length", "-width-", "//height//"],
    ]
    out["suggest_mapping"] = [{"columns": c, "matched": {k: v for k, v in I.suggest_mapping(c).items() if v},
                               "norm": [I._norm(x) for x in c], "strip_unit": [I._strip_unit(I._norm(x)) for x in c]}
                              for c in column_sets]
    names = ([None, "", "Length", "Length (in)", "length_in", "Length in inches", 'Length (")', "Length \"", "Length '",
              "Length (ft)", "Height [feet]", "foot length", "Length cm", "length_cm", "Length (CM)", "Length, cm",
              "Length: mm", "length.mm", "Length (m)", "Length m", "m", "Length (meters)", "metre", "Length (in/cm)",
              "Length in cm", "Length (inch) (2)", "inches", "centimetres", "centimeter", "millimetre", "millimeters",
              "Weight (lb)", "weight_kg", "Weight lbs", "weight (pounds)", "pound", "Weight (kgs)", "kilogram",
              "kilograms", "kilo", "kilos", "Weight (lb/kg)", "weight", "Max load (KG)", "Unit Wt. (lbs)", "lb-kg",
              "Length(cm)", "Length[cm]", "cm.", "Längecm", "minimum", "main", "incm", "Weight in kg", "Width (in) (2)"]
             + [f"x ({w})" for ws in list(I._LENGTH_WORDS.values()) + list(I._WEIGHT_WORDS.values()) for w in ws])
    out["header_unit"] = [{"column": n, "length": I.header_unit(n, I._LENGTH_WORDS),
                           "weight": I.header_unit(n, I._WEIGHT_WORDS)} for n in names]
    lines = [{"order_number": "SO-1", "order_line": "1", "sku": "A"}, {"order_number": "", "order_line": "", "sku": "A"},
             {"order_number": "Straße", "order_line": "ΣΟΦΟΣ", "sku": "İ-ǅ-ﬁ"}, {"order_number": "so-1", "sku": "x"},
             {"order_number": "", "order_line": "L1", "sku": ""}]
    out["group_key"] = [{"line": x, "key": jsonable(I.group_key(x))} for x in lines]
    out["casefold"] = [{"text": s, "folded": s.casefold(), "lower": s.lower()}
                       for s in ["PLT-001", "Straße", "ΣΟΦΟΣ", "İstanbul", "ǅungla", "ﬁne ﬂour", "ŉ ǰ ΐ", "ẞ", "Ωmega",
                                 "\u1e9e\u0130\u0149", "plain", "", "Ⅷ", "𐐀𐐨", "ᾈ ᾘ ᾨ", "K K"]]

    def base(**kw):
        line = {"id": "row-1", "sku": "A", "name": "A", "description": "", "length_cm": 10.0, "width_cm": 10.0,
                "height_cm": 10.0, "weight_kg": 1.0, "quantity": 10, "freight_type": "carton", "rotation": "any",
                "allowed_up": None, "stackable": True, "max_stack": None, "max_load_kg": None,
                "max_stack_height_cm": None, "fragile": False, "floor_only": False, "priority": 0, "destination": "",
                "delivery_stop": None, "order_number": "", "category": "", "handling": "", "source_row": 2,
                "order_line": "", "qty_packed": 0, "pallet_label": "", "pallet_barcode": "", "pallet_complete": None}
        line.update(kw)
        return line
    sets = {
        "plain": ([base(), base(sku="B", source_row=3)], False),
        "empty": ([], True),
        "grouped": ([base(order_number="O", order_line="1", qty_packed=4, pallet_label="P1", pallet_barcode="B1"),
                     base(order_number="o", order_line="1", sku="a", qty_packed=6, pallet_label="p1", quantity=12,
                          pallet_barcode="b1", weight_kg=None, source_row=3),
                     base(order_number="O", order_line="1", qty_packed=1, pallet_label="P2", pallet_barcode="B1",
                          quantity=11, source_row=4),
                     base(order_number="O", order_line="2", sku="B", qty_packed=0, pallet_label="P2", weight_kg=None,
                          source_row=5),
                     base(order_number="O", order_line="2", sku="B", qty_packed=3, pallet_label="P3", weight_kg=2.5,
                          pallet_complete=True, source_row=6),
                     base(order_number="O", order_line="3", sku="C", qty_packed=10, pallet_label="P3",
                          pallet_complete=False, source_row=7),
                     base(order_number="", order_line="3", sku="C", qty_packed=10, pallet_label="P4", source_row=8),
                     base(order_number="", order_line="3", sku="C", qty_packed=0, pallet_label="P5",
                          pallet_complete=True, source_row=None),
                     base(sku="D", qty_packed=10, pallet_label="P6", pallet_barcode="X", source_row=10),
                     base(sku="E", qty_packed=10, pallet_label="P7", pallet_barcode="x", source_row=11),
                     base(sku="F", qty_packed=10, pallet_label="Straße", source_row=12),
                     base(sku="G", qty_packed=10, pallet_label="STRASSE", source_row=13),
                     base(sku="H", qty_packed=10, pallet_label="strasse", source_row=14)], True),
        "same_rows_not_grouped": ([base(order_number="O", order_line="1", qty_packed=4, pallet_label="P1"),
                                   base(order_number="O", order_line="1", qty_packed=6, pallet_label="P1")], False),
        "one_complete": ([base(qty_packed=10, pallet_label="P1")], False),
        "two_complete": ([base(qty_packed=10, pallet_label="P1"), base(sku="B", qty_packed=10, pallet_label="P2"),
                          base(sku="C", qty_packed=2, pallet_label="P3")], False),
        "spelling_key": ([base(qty_packed=1, pallet_label="P1", pallet_barcode="spelling:p1"),
                          base(sku="B", qty_packed=1, pallet_label="p1")], False),
    }
    out["assemble"] = []
    for name, (rows, grouped) in sets.items():
        src = json.loads(json.dumps(rows))
        lines_, pallets_, notes = I.assemble(rows, grouped)
        out["assemble"].append({"name": name, "rows": src, "grouped": grouped,
                                "result": tidy_commit({"lines": lines_, "pallets": pallets_, "notes": notes})})
    out["template_table"] = [{"units": u, "examples": e, "header": I.template_table(u, e)[0],
                              "rows": I.template_table(u, e)[1]}
                             for u in ("imperial", "metric", "other") for e in (True, False)]
    out["template_csv"] = [{"units": u, "base64": base64.b64encode(I.template_csv(u)).decode()}
                           for u in ("imperial", "metric")]
    return out


def casefold_table() -> str:
    lines = ["# Unicode case folding (full): a character, then what it becomes. Characters not listed stay as they are."]
    for cp in range(0x110000):
        if 0xD800 <= cp <= 0xDFFF:
            continue
        folded = chr(cp).casefold()
        if folded != chr(cp):
            lines.append(f"{cp:04X} " + " ".join(f"{ord(c):04X}" for c in folded))
    return "\n".join(lines) + "\n"


# ------------------------------------------------------------------------------ template check
def describe_workbook(data: bytes) -> dict:
    """Everything a reader sees of a workbook: sheets, cells with their type and look, sizes, panes."""
    from openpyxl import load_workbook
    from openpyxl.utils import get_column_letter
    wb = load_workbook(io.BytesIO(data))
    out = {"sheetnames": wb.sheetnames, "active": wb.active.title, "epoch": str(wb.epoch),
           "defined_names": sorted(wb.defined_names.keys()), "named_styles": list(wb.named_styles), "sheets": {}}

    def color(c):
        if c is None:
            return None
        return {"type": c.type, "rgb": c.rgb if c.type == "rgb" else None,
                "theme": c.theme if c.type == "theme" else None, "indexed": c.indexed if c.type == "indexed" else None}
    for ws in wb.worksheets:
        s = {"state": ws.sheet_state, "dimensions": ws.dimensions, "max_row": ws.max_row, "max_column": ws.max_column,
             "freeze_panes": ws.freeze_panes, "merged": sorted(str(r) for r in ws.merged_cells.ranges),
             "validations": len(ws.data_validations.dataValidation), "auto_filter": ws.auto_filter.ref,
             "conditional": len(list(ws.conditional_formatting)), "tables": sorted(ws.tables.keys()),
             "protection": bool(ws.protection.sheet), "print_area": ws.print_area,
             "tab_color": color(ws.sheet_properties.tabColor), "cells": {}, "widths": {}, "hidden_columns": [],
             "heights": {}, "hidden_rows": []}
        pane = ws.sheet_view.pane
        s["pane"] = None if pane is None else {"xSplit": pane.xSplit, "ySplit": pane.ySplit,
                                               "topLeftCell": pane.topLeftCell, "activePane": pane.activePane,
                                               "state": pane.state}
        s["selection"] = [{"pane": x.pane} for x in ws.sheet_view.selection]
        for key, dim in ws.column_dimensions.items():
            first = dim.min or 0
            last = dim.max or first
            for i in range(first, last + 1):
                letter = get_column_letter(i)
                if dim.width is not None and dim.customWidth:
                    s["widths"][letter] = float(dim.width)
                if dim.hidden:
                    s["hidden_columns"].append(letter)
        for n, dim in ws.row_dimensions.items():
            if dim.height is not None:
                s["heights"][str(n)] = float(dim.height)
            if dim.hidden:
                s["hidden_rows"].append(n)
        for row in ws.iter_rows():
            for c in row:
                f, fill, al = c.font, c.fill, c.alignment
                s["cells"][c.coordinate] = {
                    "value": c.value, "python_type": type(c.value).__name__, "data_type": c.data_type,
                    "number_format": c.number_format, "comment": None if c.comment is None else c.comment.text,
                    "hyperlink": None if c.hyperlink is None else c.hyperlink.target,
                    "font": {"name": f.name, "size": f.sz, "bold": bool(f.b), "italic": bool(f.i),
                             "underline": f.u, "strike": bool(f.strike), "color": color(f.color),
                             "family": f.family, "scheme": f.scheme, "vertAlign": f.vertAlign},
                    "fill": {"type": fill.fill_type, "fg": color(fill.fgColor), "bg": color(fill.bgColor)},
                    "alignment": {"horizontal": al.horizontal, "vertical": al.vertical, "wrap_text": bool(al.wrap_text),
                                  "indent": al.indent, "rotation": al.text_rotation, "shrink": bool(al.shrink_to_fit)},
                    "border": {side: getattr(c.border, side).style for side in ("left", "right", "top", "bottom")},
                    "protection": {"locked": c.protection.locked, "hidden": c.protection.hidden},
                }
        out["sheets"][ws.title] = s
    return out


def differences(a, b, path="$") -> list[str]:
    if type(a) is not type(b):
        return [f"{path}: {a!r} ({type(a).__name__}) in the original, {b!r} ({type(b).__name__}) here"]
    if isinstance(a, dict):
        out = []
        for k in a:
            if k not in b:
                out.append(f"{path}.{k}: missing here")
            else:
                out += differences(a[k], b[k], f"{path}.{k}")
        out += [f"{path}.{k}: not in the original" for k in b if k not in a]
        if list(a) != list(b) and not out:
            out.append(f"{path}: order differs")
        return out
    if isinstance(a, list):
        if len(a) != len(b):
            return [f"{path}: {len(a)} items in the original, {len(b)} here"]
        return [d for i, (x, y) in enumerate(zip(a, b)) for d in differences(x, y, f"{path}[{i}]")]
    return [] if a == b else [f"{path}: {a!r} in the original, {b!r} here"]


TEMPLATES = {
    "imperial.xlsx": ("imperial", True, None),
    "metric.xlsx": ("metric", True, None),
    "imperial-no-examples.xlsx": ("imperial", False, None),
    "metric-extra.xlsx": ("metric", True, [["X-1", "Extra", 3, 10.5, 20, 30, 4.25, "no", "", "", "no", "fixed", "no",
                                             "no", "Köln", 1, 0, "SO-9", "Misc", "crate", "", "", "", ""],
                                            ["X-2", None, True, 1e20, -0.5]]),
}


def check_template(folder: Path) -> int:
    bad = 0
    for name, (units_, examples, extra) in TEMPLATES.items():
        path = folder / name
        if not path.is_file():
            print(f"{name}: not found in {folder}")
            bad += 1
            continue
        ours = path.read_bytes()
        theirs = I.template_xlsx(units_, examples, extra)
        diffs = differences(describe_workbook(theirs), describe_workbook(ours))
        # the importer must also read both the same way
        a, b = I.Import("t.xlsx", theirs), I.Import("t.xlsx", ours)
        if tables(a.sheets) != tables(b.sheets):
            diffs.append("the importer reads the two workbooks differently")
        cells_ = sum(len(s["cells"]) for s in describe_workbook(theirs)["sheets"].values())
        print(f"{name}: {cells_} cells compared, {len(diffs)} difference(s)")
        for d in diffs[:60]:
            print("   " + d)
        bad += len(diffs)
    return 1 if bad else 0


def main() -> int:
    if len(sys.argv) > 1 and sys.argv[1] == "--casefold":
        target = ROOT / "src" / "main" / "resources" / "com" / "warehousecube" / "io" / "casefold.txt"
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(casefold_table(), encoding="ascii", newline="\n")
        print("wrote", target)
        return 0
    if len(sys.argv) > 2 and sys.argv[1] == "--check-template":
        return check_template(Path(sys.argv[2]))
    if FILES.is_dir():
        for old in FILES.iterdir():
            old.unlink()
    R = Recorder()
    for build in (original_tests, example_files, units, headers, cell_types, structure, legacy, text_files, validation,
                  pallets, applying, limits):
        build(R)
    R.write()
    (OUT / "functions.json").write_text(json.dumps(functions(), ensure_ascii=False, separators=(",", ":")),
                                        encoding="utf-8")
    (OUT / "messages.txt").write_text("\n".join(sorted(R.messages)) + "\n", encoding="utf-8")
    total = sum(len(c) for c in R.groups.values())
    size = sum(p.stat().st_size for p in OUT.rglob("*") if p.is_file())
    print(f"{total} cases in {len(R.groups)} groups, {len(R.messages)} distinct messages, {size / 1e6:.1f} MB")
    return 0


if __name__ == "__main__":
    sys.exit(main())
