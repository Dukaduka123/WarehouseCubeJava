"""Reference results for the reports (``wcapp/exports.py``): the CSV, the two workbooks, the PDF
report and the printable pages.

Run with the original application's interpreter and its ``src`` on the path:

    PYTHONPATH=../WarehouseCubeApp/src ../WarehouseCubeApp/.venv/Scripts/python.exe parity/make_io_exports_golden.py

Writes ``src/test/resources/golden/io/exports/``:

* ``functions.json``   the small pieces: unit texts, percentages, picture data, barcodes, constants
* ``paragraphs.json.gz`` how texts of the PDF report break into lines, and widths of texts
* ``projects/*.json.gz`` the projects given to the report functions (several cases share one)
* ``truck/*.json.gz``  one case each: project, selected plans, units, pictures, and what the four
                       reports of a truck plan are (CSV bytes, the printable page, a description of
                       the workbook, a description of the PDF), or how each one fails
* ``pallets/*.json.gz`` one case each: project, units, what the pallet arranging and pallet loading
                       modules answer for it (``stack_capacity`` of every pallet, ``results``), the
                       description of the pallet workbook and every printable pallet page
* ``pdf/*.pdf``        the original's PDF reports themselves, for a comparison with one reader
* ``index.json``       the names of the cases

It also writes ``src/main/resources/com/warehousecube/io/pdf-metrics.txt``, the character widths
and codes of the built-in PDF fonts as the original's PDF library has them.

The clock of the reports stands at 2026-01-31 09:05. Workbooks are described by
``xlsx_describe.py``, PDFs by ``pdf_describe.py`` (the virtual environment has no PDF reader, so
that small reader is used on both sides).
"""

from __future__ import annotations

import base64
import copy
import gzip
import hashlib
import io
import json
import os
import random
import shutil
import sys
import tempfile
from datetime import datetime
from pathlib import Path

sys.dont_write_bytecode = True
os.environ["PYTHONDONTWRITEBYTECODE"] = "1"
if not os.environ.get("WAREHOUSECUBE_DATA_DIR"):
    os.environ["WAREHOUSECUBE_DATA_DIR"] = tempfile.mkdtemp(prefix="wc-exports-golden-")

HERE = Path(__file__).resolve().parent
ORIGINAL = HERE.parent.parent / "WarehouseCubeApp"
GOLDEN = HERE.parent / "src" / "test" / "resources" / "golden" / "io"
OUT = GOLDEN / "exports"
STORED = GOLDEN / "storage" / "projects"

sys.path.insert(0, str(HERE))
sys.path.insert(0, str(ORIGINAL / "tests"))

import reportlab.rl_config  # noqa: E402

reportlab.rl_config.invariant = 1          # no creation time or random identifier inside the PDF

import manifests as M  # noqa: E402
import pallet_scenarios as S  # noqa: E402
import pdf_describe  # noqa: E402
import xlsx_describe  # noqa: E402
from wcapp import exports, loadplan, palletize, storage  # noqa: E402
from wcapp import planner as P  # noqa: E402
from wcapp import warehouse as W  # noqa: E402


class _Clock:
    @staticmethod
    def now(tz=None):
        return datetime(2026, 1, 31, 9, 5, 7)


exports.datetime = _Clock

IN_LB = {"length": "in", "weight": "lb"}
CM_KG = {"length": "cm", "weight": "kg"}
ALL_UNITS = [{"length": a, "weight": b} for a in ("in", "ft", "cm", "mm", "m") for b in ("lb", "kg")]


def b64(data: bytes) -> str:
    return base64.b64encode(data).decode("ascii")


def roundtrip(doc):
    return json.loads(json.dumps(doc))


def write_json(path: Path, value) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(value, indent=1), encoding="utf-8")


def write_gz(path: Path, value) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    raw = json.dumps(value, separators=(",", ":")).encode("utf-8")
    with open(path, "wb") as f, gzip.GzipFile(fileobj=f, mode="wb", mtime=0) as g:
        g.write(raw)


_projects: dict[str, str] = {}


def keep_project(project: dict) -> str:
    raw = json.dumps(project, separators=(",", ":")).encode("utf-8")
    key = hashlib.sha1(raw).hexdigest()[:12]
    if key not in _projects:
        write_gz(OUT / "projects" / (key + ".json.gz"), project)
        _projects[key] = key
    return key


def outcome(fn) -> dict:
    try:
        return fn()
    except ValueError as e:
        return {"error": str(e)}
    except Exception as e:  # noqa: BLE001 - recorded as a breakdown
        return {"crash": type(e).__name__, "message": str(e)}


# --------------------------------------------------------------------------------- pictures
def png(width=480, height=230, seed=1) -> bytes:
    from PIL import Image, ImageDraw
    rng = random.Random(seed)
    im = Image.new("RGB", (width, height), (245, 246, 248))
    d = ImageDraw.Draw(im)
    for _ in range(14):
        x, y = rng.randint(0, max(0, width - 40)), rng.randint(0, max(0, height - 40))
        d.rectangle([x, y, x + rng.randint(20, 120), y + rng.randint(20, 90)],
                    fill=(rng.randint(0, 255), rng.randint(0, 255), rng.randint(0, 255)), outline=(20, 20, 20))
    out = io.BytesIO()
    im.save(out, "PNG", optimize=True)
    return out.getvalue()


def jpeg() -> bytes:
    from PIL import Image
    im = Image.new("RGB", (200, 320), (40, 90, 200))
    out = io.BytesIO()
    im.save(out, "JPEG", quality=60)
    return out.getvalue()


def data_url(data: bytes, kind="image/png") -> str:
    return f"data:{kind};base64," + b64(data)


# ------------------------------------------------------------------------------ small pieces
def part_functions():
    lengths = [None, 0, 0.0, 1, 2.54, 30.48, 100, 100.0, 121.92, 1600.2, 0.05, 0.127, 1.27, 3.175, 251.46, 99999.999,
               1234567.891, 12.345, 0.004, 2.5, 7.62, 1e-9, 1e7, 15.24, 45.72, 0.635, 33.02]
    weights = [None, 0, 0.0, 1, 0.45359237, 453.59237, 430.0, 20411.66, 0.02, 0.0226796185, 999.95, 1000, 1e6,
               12345.678, 0.5, 22.6796185, 4535.92, 499.999, 1133.980925]
    volumes = [None, 0, 0.0, 1, 80, 80.0, 0.028316846592, 109.2345, 1234.5678, 0.004, 99.995, 1e6, 12345678.9, 3,
               1000, 1000.0, 0.005, 2.675]
    units = []
    for spec in ALL_UNITS + [None, {}, {"length": "yd", "weight": "st"}, {"length": "cm"}, {"weight": "kg"}]:
        u = exports.Units(spec)
        units.append({
            "units": spec, "length": u.length, "weight": u.weight, "imperial": u.imperial, "vol_unit": u.vol_unit,
            "len": [[v, u.len(v), u.len_text(v)] for v in lengths],
            "wt": [[v, u.wt(v), u.wt_text(v)] for v in weights],
            "vol": [[v, u.vol(v), u.vol_text(v)] for v in volumes],
            "dims": [[a, b, c, u.dims(a, b, c)] for a, b, c in
                     [(121.92, 101.6, 127.0), (60, 40, 40), (0.5, 1e6, 33.333), (1600.2, 251.46, 274.32), (1, 2, 3)]],
        })
    pct = [[v, exports.pct(v)] for v in [None, 0, 0.0, 1, 1.0, 0.5, 0.12345, 0.99949, 0.9995, 1.2345, 0.0005, 0.00049,
                                         0.125, 0.0625, 0.8765432, -0.25, 12, 0.3335, 0.2225]]

    good = b64(png(40, 20, 5))
    urls = [None, "", "nocomma", "data:image/png;base64," + good, "," + good, "data:image/png;base64,",
            "data:text/plain;base64,QUJD", "x,QUJD", "x,QUJ", "x,QU", "x,Q", "x,QUI=", "x,QUI", "x,QQ==", "x,QQ=",
            "x,QQ=x=", "x,QQ=x", "x,Q=Q=", "x,=QUJD", "x,QUJD=", "x,QUJD==QUJD", "x,QQ==QUJD", "x,QUJ=D",
            "x,QU JD\n", "x,QU-JD", "x,\u00e9", "x,QUI=QUJD", "x,Q===", "x,QUJDQ", "x,QUJD,QUJD", "x,!!!!", "x,====",
            "x,QUJDRA", "x,QUJDRA=", "x,QUJDRA==", "x,QUJDRA===", "x,QUJDR", "x,QUJDR===", "x,Q\u0142UJD",
            "x,QU\tJD\r\n", "x,_-_-", "x,+/+/", "x,QUJD=A", "x,Q=U=J=D=", "x,QUJ==D=", "x,QU=J=D", "x,A=", "x,AA=A"]
    images = []
    for url in urls:
        raw = exports._image_bytes(url)
        images.append([url, None if raw is None else b64(raw)])

    from reportlab.graphics.barcode.code39 import Standard39
    rng = random.Random(39)
    alphabet = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ-. $/+%"
    texts = [None, "", " ", "PLT-001", "plt-001", " plt-002 ", "A", "*", "A*B", "PLT_001", "ÄB", "stra\u00dfe", "\ufb01ne",
             "A" * 32, "A" * 33, "1" * 31 + "\u00df", "1" * 32 + "\u00df", "PLT 001", "PLT\t001", "\u00a0X\u2003", "a.b$c/d+e%f",
             "0", "9", "-", ".", "$", "/", "+", "%", "x y", "\u0131", "\u017f", "\u0130", "i\u0307", "Plt-00\u0661", "\u2163",
             "PLT-001\n", "\nPLT-001", "PLT\n001", "\u212a", "\u00b5", "\U0001F69A", "1.5", "-0", "TRUE"]
    texts += [c for c in alphabet] + [a + b for a in "A0-" for b in alphabet]
    for _ in range(320):
        texts.append("".join(rng.choice(alphabet) for _ in range(rng.randint(1, 32))))
    for i in range(1, 120, 7):
        texts += [f"PLT-{i:03d}", f"M-{i:04d}", f"{i:08d}"]
    codes = []
    for t in texts:
        svg = exports._code39_svg(t)
        row = {"text": t, "svg": svg}
        if svg:
            code = Standard39(str(t).strip().upper(), checksum=0)
            code.validate()
            code.encode()
            code.decompose()
            row.update(encoded=code.encoded, bars=code.decomposed)
        codes.append(row)

    from reportlab.graphics.barcode import code39
    kinds = [{"kind": "loaded"}, {"kind": "ready"}, {"kind": "in_packing"}, {"kind": "forecast"},
             {"kind": "loaded", "loose": True}, {"kind": "ready", "loose": True}, {"kind": "forecast", "loose": 1},
             {"kind": "loaded", "consolidation": "c-1"}, {"kind": "ready", "consolidation": "c-1"},
             {"kind": "in_packing", "consolidation": "c-1", "loose": True}, {"kind": "ready", "loose": False,
                                                                           "consolidation": None}]
    reasons = [{"reason": k} for k in P.UNPLACED_REASONS] + [
        {"reason": "nonsense"}, {"reason": "nonsense", "reason_text": "Because."}, {"reason_text": "Only text"}, {},
        {"reason": None, "reason_text": ""}, {"reason": "missing_info", "reason_text": "ignored"}]
    write_json(OUT / "functions.json", {
        "constants": {"CM_PER": exports.CM_PER, "KG_PER": exports.KG_PER, "LEN_DECIMALS": exports.LEN_DECIMALS,
                      "DISCLAIMER": exports.DISCLAIMER, "TURN": exports.TURN, "STEP_HEADER": exports.STEP_HEADER,
                      "LOAD_HEADER": exports.LOAD_HEADER, "PALLET_DISCLAIMER": exports.PALLET_DISCLAIMER,
                      "version": exports.__version__},
        "units": units, "pct": pct, "images": images, "codes": codes,
        "code39": {"patterns": {k: v[0] for k, v in code39._patterns.items()},
                   "values": {k: v[1] for k, v in code39._patterns.items()}},
        "kinds": [[k, exports._kind_text(k)] for k in kinds],
        "reasons": [[r, exports._reason(r)] for r in reasons],
    })
    breaks, widths_of = paragraphs()
    write_gz(OUT / "paragraphs.json.gz", {"paragraphs": breaks, "widths": widths_of})
    print("paragraphs:", len(breaks), "line breakings,", len(widths_of), "widths")
    print("functions:", len(units), "unit sets,", len(images), "pictures,", len(codes), "barcodes,",
          sum(1 for c in codes if c["svg"]), "with bars")



# ------------------------------------------------------------------------- PDF text metrics
METRICS = HERE.parent / "src" / "main" / "resources" / "com" / "warehousecube" / "io" / "pdf-metrics.txt"
PDF_FONTS = ("Helvetica", "Helvetica-Bold", "Symbol", "ZapfDingbats")


def part_metrics():
    """The character widths and the character-to-code tables of the four built-in PDF fonts the
    report uses, as the original's PDF library has them (a resource of the Java program)."""
    from reportlab.pdfbase import pdfmetrics
    out = ["# Character widths (thousandths of the font size, by code 0..255) and character codes of the",
           "# built-in PDF fonts of the loading report. Written by parity/make_io_exports_golden.py."]
    seen = []
    for name in PDF_FONTS:
        f = pdfmetrics.getFont(name)
        out.append(f"font {name} {f.encName}")
        out.append("widths " + " ".join(str(int(w)) for w in f.widths))
        if f.encName not in seen:
            seen.append(f.encName)
    for enc in seen:
        out.append(f"encoding {enc}")
        pairs = []
        for cp in range(0x110000):
            if 0xD800 <= cp <= 0xDFFF:
                continue
            try:
                b = chr(cp).encode(enc)
            except UnicodeEncodeError:
                continue
            assert len(b) == 1
            pairs.append(f"{cp:x}:{b[0]:x}")
        out.append(" ".join(pairs))
    METRICS.parent.mkdir(parents=True, exist_ok=True)
    METRICS.write_text("\n".join(out) + "\n", encoding="ascii", newline="\n")
    print("metrics:", METRICS.stat().st_size, "bytes")


PARA_TEXTS = [
    "", " ", "plain text here", "a & b<c> d'e \"f\"  two", "x&amp;y", "  lead & trail  ", "it's", "<b>bold</b>",
    "a\u00a0b & c", "a\nb & c\td", "&", " & ", "a &\n b", "<>", "& &", "'", "''", "a'", "'a", "a ' b",
    "A very long description without any restraint " * 12, "long " * 90, "x" * 420, "W" * 70,
    "Position 12.5 from front, 3 from left, 0 up (in)", "Don't stack: fragile & \"this side up\" <keep dry>",
    "word " * 7 + "W" * 200 + " tail words follow here", "it's " * 60, ("a&b " * 50).strip(), "'" * 150,
    "\u00dcn\u00efc\u00f6d\u00e9 \u2013 na\u00efve caf\u00e9 \u00b3 \u00d7 \u20ac \u2030", "\u0395\u03bb\u03bb\u03b7\u03bd\u03b9\u03ba\u03ac \u03b1\u03b2\u03b3 \u2192 \u2211",
    "\u65e5\u672c\u8a9e\u306e\u30c6\u30ad\u30b9\u30c8", "\U0001F69A truck \u2713 check", "a\u00a0b\u2028c", "tab\there", "control \x01 character",
    "soft\u00adhyphen word", "zero\u200bwidth and\u00a0nbsp\u200bmix", "first line\nsecond\u00a0line\nthird\u200bline",
    "carriage\rreturn\r\nand more", "Best valid plan found within the Quick search (0.1 s, 14 strategy runs). A heuristic "
    "result, not a proven optimum.", "121.9 x 101.6 x 127 cm", "PAL-A", "48 x 40 x 50 in", "a  b   c    d",
    "\u2003em space \u3000ideographic", "x" * 30 + "'" + "y" * 30 + "&" + "z" * 30, "ab " + "M'" * 40 + " cd ef",
    "The quick brown fox jumps over the lazy dog. " * 6, "1,234.5 lb", "SO-1001, SO-1002, SO-1003, SO-1004, SO-1005",
    "\u00a0", "\u00a0 \u00a0", "end with nbsp\u00a0", "\u00a0start", "a\u00a0" * 40, "i" * 500, "W W W W W W W W W W W W",
]


def paragraphs():
    """How texts break into lines, for the widths and looks the report uses."""
    import html as H
    from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
    from reportlab.pdfbase.pdfmetrics import stringWidth
    from reportlab.platypus import Paragraph
    styles = getSampleStyleSheet()
    looks = {
        "small": ParagraphStyle("small", parent=styles["BodyText"], fontSize=7.5, leading=9),
        "body": ParagraphStyle("body", parent=styles["BodyText"], fontSize=9, leading=11.5),
        "h1": ParagraphStyle("h1", parent=styles["Heading1"], fontSize=18, spaceAfter=4),
        "h2": ParagraphStyle("h2", parent=styles["Heading2"], fontSize=12.5, spaceBefore=10, spaceAfter=4),
    }
    looks["th"] = ParagraphStyle("th", parent=looks["small"], fontName="Helvetica-Bold")
    widths = [16.8, 31.2, 45.6, 52.8, 74.4, 96.0, 103.2, 160.8, 218.4, 369.6, 506.4, 571.2, 693.6, 5.0, 2.0]
    out = []
    for text in PARA_TEXTS:
        for look, st in looks.items():
            for w in widths:
                if look in ("h1", "h2") and w != 693.6:
                    continue
                if look in ("body",) and w not in (160.8, 506.4, 693.6, 31.2):
                    continue
                p = Paragraph(H.escape(text), st)
                _, height = p.wrap(w, 10000)
                bl = p.blPara
                if bl.kind == 0:
                    lines = [[extra, " ".join(words), len(words)] for extra, words in bl.lines]
                else:
                    lines = [[ln.extraSpace, "".join(x.text for x in ln.words), ln.wordCount] for ln in bl.lines]
                out.append({"text": text, "look": look, "width": w, "kind": bl.kind, "height": height, "lines": lines})
    widths_of = [[t, f, size, stringWidth(t, f, size)] for t in PARA_TEXTS[:45] + [" ", "-", "W", "\x7f\x80\x81\x8d\xa0\xad"]
                 for f, size in (("Helvetica", 7.5), ("Helvetica", 9), ("Helvetica-Bold", 18), ("Helvetica-Bold", 7.5),
                                 ("Helvetica", 7))]
    return out, widths_of


# ------------------------------------------------------------------------------ truck plans
PDF_KEPT: list[str] = []


def truck_case(name: str, project: dict, plan_ids=None, units=None, images=None, keep_pdf=True) -> dict:
    project = roundtrip(project)
    images = roundtrip(images)
    case = {"name": name, "project": keep_project(project), "plan_ids": plan_ids, "units": units, "images": images}

    def run(fn):
        return fn(copy.deepcopy(project))

    case["csv"] = outcome(lambda: {"b64": b64(run(lambda p: exports.csv_bytes(p, plan_ids, units)))})
    case["html"] = outcome(lambda: {"text": run(lambda p: exports.print_html(p, plan_ids, units, images))})
    case["xlsx"] = outcome(lambda: xlsx_describe.describe(run(lambda p: exports.xlsx_bytes(p, plan_ids, units))))

    def pdf():
        data = run(lambda p: exports.pdf_bytes(p, plan_ids, units, images))
        if keep_pdf:
            (OUT / "pdf").mkdir(parents=True, exist_ok=True)
            (OUT / "pdf" / (name + ".pdf")).write_bytes(data)
            PDF_KEPT.append(name)
        return pdf_describe.describe(data)

    case["pdf"] = outcome(pdf)
    write_gz(OUT / "truck" / (name + ".json.gz"), case)
    return case


def report_project(raw: dict) -> dict:
    """The project as the report methods of the application prepare it."""
    project, _ = storage.clean_project({**raw, "format": storage.PROJECT_FORMAT, "version": storage.PROJECT_VERSION},
                                       recheck=True)
    return project


def small_project(**more) -> dict:
    settings = P.normalize_settings({"mode": "quick"})
    truck = P.normalize_truck(M.truck())
    lines = [P.normalize_line(d) for d in (
        M.line("PAL", 121.92, 101.6, 127.0, 6, 430.0, freight_type="pallet", rotation="upright", max_stack=2,
               max_load_kg=450.0, destination="Columbus, OH", order_number="SO-1", category="Flooring"),
        M.line("BOX", 60.0, 40.0, 40.0, 24, 11.0, delivery_stop=2),
        M.line("TV", 139.7, 20.32, 86.36, 4, 21.8, rotation="upright", stackable=False, fragile=True),
        M.line("BAD", None, 10, 10, 2))]
    good = [line for line in lines if P.plannable(line)]
    plan = P.plan_truck(truck, good, settings, hash_value=P.input_hash([truck], lines, settings))
    return {"name": "Small load", "units": dict(IN_LB), "trucks": [truck], "active_truck_id": truck["id"],
            "lines": lines, "settings": settings, "plans": [plan],
            "remaining": [{"line_id": lines[-1]["id"], "count": 2, "reason": "missing_info", "reason_text": "x"}],
            "import_info": None, **more}


def plan_for(truck: dict, lines: list[dict], **settings) -> tuple[dict, list[dict], dict]:
    s = P.normalize_settings({"mode": "quick", **settings})
    t = P.normalize_truck(truck)
    ls = [P.normalize_line(d) for d in lines]
    good = [line for line in ls if P.plannable(line)]
    return P.plan_truck(t, good, s, hash_value=P.input_hash([t], ls, s)), ls, s


NASTY = ["<b>bold</b> & \"quoted\" 'single'", "=SUM(A1:A9)", "#N/A", "comma, semicolon; \"double\"", "line one\nline two",
         "tab\there", " leading and trailing ", "Ünïcödé – naïve café ³ × € ‰", "Ελληνικά αβγ → ∑", "日本語のテキスト",
         "עברית", "\U0001F69A truck \u2713 check", "a\u00a0b\u2028c", "%s {0} ${x} \\n \\", "'; DROP TABLE x; --",
         "<script>alert(1)</script>", "&amp;&lt;&#x27;", "+1-800", "-5", "@cmd", "0012", "1e5", "TRUE", "",
         "W" * 70, "long " * 90, "x" * 420, "A very long description without any restraint " * 12]


def spoil(project: dict, seed: int) -> dict:
    """Puts awkward text everywhere text is shown."""
    rng = random.Random(seed)
    p = roundtrip(project)
    pool = list(NASTY)

    def text():
        return pool[rng.randrange(len(pool))]

    p["name"] = "Report <1> & \"co\" 'x' – \u00dcnï \U0001F69A " + "n" * 40
    for line in p["lines"]:
        for k in ("sku", "name", "destination", "order_number", "category"):
            line[k] = text()
    for plan in p["plans"]:
        plan["truck"]["name"] = "Trailer <\u00c4> & 'co' \"x\" " + text()
        plan["truck"]["note"] = text() + " / " + text()
        for line in plan["lines"]:
            for k in ("sku", "name", "destination", "order_number", "category"):
                line[k] = text()
        for i, pl in enumerate(plan["placements"]):
            if i % 3 == 0:
                pl["notes"] = [text(), text()]
            if i % 4 == 0:
                pl["instruction"] = "Step\n" + text() + "\nthird line"
                pl["instruction_in"] = "Step\n" + text() + " (in)\nthird line"
            if i % 5 == 0:
                pl["turn"] = "upside <down>"
        for w in plan["warnings"]:
            w["message"] = text() + " " + w["message"]
        for x in plan["unplaced"]:
            x["reason_text"] = text()
        for c in plan["validation"]["checks"]:
            c["label"] = c["label"] + " " + text()
            if rng.random() < 0.5:
                c["note"] = text()
    for r in p.get("remaining") or []:
        r["reason_text"] = text()
    return p


def part_truck():
    names = []

    def add(name, *a, **k):
        case = truck_case(name, *a, **k)
        names.append(name)
        state = {k: ("ok" if not ({"error", "crash"} & set(case[k])) else next(iter(case[k].values())))
                 for k in ("csv", "html", "xlsx", "pdf")}
        pages = case["pdf"].get("page_count")
        print(f"  {name}: pdf pages {pages}; " + ", ".join(f"{k}={v}" for k, v in state.items() if v != "ok"))

    picture, tall, photo = data_url(png()), data_url(png(200, 420, 3)), data_url(jpeg(), "image/jpeg")

    # ---- the stored project files, as the application prepares them for a report
    index = json.loads((STORED / "index.json").read_text(encoding="utf-8"))
    for n, entry in enumerate(index, start=1):
        raw = json.loads((STORED / entry["file"]).read_bytes().decode("utf-8-sig"))
        try:
            project = report_project(raw)
        except Exception as e:  # noqa: BLE001
            print("  skipped", entry["name"], type(e).__name__, e)
            continue
        if not project.get("plans") and n != 6:
            continue                       # one stored project without a plan is enough
        units = project.get("units") or IN_LB
        images = {p["id"]: (picture if i % 2 == 0 else tall) for i, p in enumerate(project.get("plans") or [])}
        add(f"stored-{n:02d}", project, None, units, images if n % 3 else None)
    samples = [n for n, entry in enumerate(index, start=1) if entry["name"].startswith("sample ")]

    # ---- one small load in every unit
    small = small_project()
    pid = small["plans"][0]["id"]
    for u in ALL_UNITS:
        add(f"units-{u['length']}-{u['weight']}", small, None, u, {pid: picture})
    add("units-none", small, None, None, None)
    add("units-unknown", small, None, {"length": "yd", "weight": "st"}, {})
    add("units-partial", small, [], {"length": "m"}, {pid: photo})

    # ---- pictures
    add("picture-jpeg", small, None, IN_LB, {pid: photo})
    add("picture-tall", small, None, IN_LB, {pid: tall})
    add("picture-wide", small, None, IN_LB, {pid: data_url(png(1900, 300, 8))})
    add("picture-tiny", small, None, IN_LB, {pid: data_url(png(3, 2, 8))})
    add("picture-broken-base64", small, None, IN_LB, {pid: "data:image/png;base64,QUJ"})
    add("picture-not-a-picture", small, None, IN_LB, {pid: "data:image/png;base64," + b64(b"not a picture at all")})
    add("picture-cut-short", small, None, IN_LB, {pid: data_url(png()[:200])})
    add("picture-no-comma", small, None, IN_LB, {pid: "data:image/png;base64"})
    add("picture-other-scheme", small, None, IN_LB, {pid: "javascript:alert('x'),QUJD"})
    add("picture-for-another-plan", small, None, IN_LB, {"someone-else": picture})
    add("picture-empty-text", small, None, IN_LB, {pid: ""})
    add("picture-quote-in-url", small, None, IN_LB, {pid: "data:image/png;x=\"<&'>\";base64," + b64(png(60, 30, 2))})

    # ---- no plan, selections
    add("no-plans", {**small, "plans": []}, None, IN_LB, None)
    add("no-plans-key", {k: v for k, v in small.items() if k != "plans"}, None, IN_LB, None)
    add("unknown-plan-id", small, ["nothing"], IN_LB, None)
    add("empty-project-name", {**small, "name": ""}, None, IN_LB, {pid: picture})
    add("no-project-name", {k: v for k, v in small.items() if k != "name"}, None, CM_KG, None)

    # ---- several trucks
    trucks = [P.normalize_truck(M.truck(id="a", name="Trailer A")), P.normalize_truck(M.truck("pup_28", id="b", name="Pup B")),
              P.normalize_truck(M.truck("box_26", id="c", name="Box C"))]
    lines = [P.normalize_line(d) for d in M.overflow()]
    settings = P.normalize_settings({"mode": "quick", "planning": "multi"})
    result = P.plan_multi(trucks, lines, settings) if hasattr(P, "plan_multi") else None
    if result is None:
        from wcapp.api import Api
        api = Api(desktop=False, output_dir=tempfile.mkdtemp(prefix="wc-exports-out-"))
        try:
            job = json.loads(api.call("optimize_start", json.dumps(
                {"trucks": trucks, "lines": M.overflow(), "settings": {"mode": "quick", "planning": "multi"}})))
            import time
            while True:
                st = json.loads(api.call("job_status", json.dumps({"job_id": job["job_id"]})))
                if st["state"] != "running":
                    break
                time.sleep(0.1)
            result = st["result"]
        finally:
            api.shutdown()
    multi = {"name": "Three trucks \u2013 \u00dcn\u00efcode", "units": dict(CM_KG), "trucks": trucks, "active_truck_id": "b",
             "lines": result["plans"][0]["lines"] and lines, "settings": result["plans"][0]["settings"],
             "plans": result["plans"], "remaining": result["remaining"], "import_info": None}
    ids = [p["id"] for p in multi["plans"]]
    print("  several trucks:", len(ids), "plans")
    pics = {i: (picture if n % 2 else tall) for n, i in enumerate(ids)}
    add("multi-all", multi, None, CM_KG, pics)
    add("multi-all-imperial", multi, None, IN_LB, None)
    add("multi-first", multi, ids[:1], CM_KG, pics)
    add("multi-last", multi, ids[-1:], {"length": "ft", "weight": "lb"}, pics)
    add("multi-reversed-ids", multi, list(reversed(ids)), CM_KG, None)
    add("multi-two-and-unknown", multi, [ids[-1], "x", ids[0]], {"length": "m", "weight": "kg"}, None)
    shuffled = roundtrip(multi)
    shuffled["plans"] = list(reversed(shuffled["plans"]))
    del shuffled["plans"][0]["load_number"]
    add("multi-stored-backwards-one-without-number", shuffled, None, CM_KG, None)

    # ---- weights not known, partly known
    plan, ls, s = plan_for(M.truck("box_26"), M.no_weights())
    truck = plan["truck"]
    nw = {"name": "No weights", "units": dict(IN_LB), "trucks": [truck], "active_truck_id": truck["id"], "lines": ls,
          "settings": s, "plans": [plan], "remaining": [], "import_info": None}
    add("weights-unknown", nw, None, IN_LB, None)
    add("weights-unknown-metric", nw, None, CM_KG, {plan["id"]: picture})
    plan, ls, s = plan_for(M.truck("box_26"), M.no_weights() + [M.line("W1", 60.0, 40.0, 40.0, 30, 10.0)])
    pw = {"name": "Some weights", "units": dict(IN_LB), "trucks": [plan["truck"]], "active_truck_id": plan["truck"]["id"],
          "lines": ls, "settings": s, "plans": [plan], "remaining": [], "import_info": None}
    add("weights-partly-known", pw, None, IN_LB, None)
    add("weights-partly-known-metric", pw, None, {"length": "mm", "weight": "kg"}, None)

    # ---- a truck with everything: structures, clearances, axles, a note, a preset that is not verified
    full_truck = M.truck(name="Reefer 7", verified=False, preset="reefer_53", clearance_top_cm=10.0, clearance_rear_cm=20.0,
                         axle_count=3, note="Door seal is worn; load the left side first.",
                         structures=[{"kind": "wheel_well", "name": "", "x_cm": 300.0, "y_cm": 0.0, "z_cm": 0.0,
                                      "length_cm": 120.0, "width_cm": 30.0, "height_cm": 40.0},
                                     {"kind": "refrigeration_unit", "name": "Front unit", "x_cm": 0.0, "y_cm": 20.0, "z_cm": 100.0,
                                      "length_cm": 60.0, "width_cm": 200.0, "height_cm": 100.0}])
    try:
        plan, ls, s = plan_for(full_truck, M.mixed())
        ft = {"name": "Mixed load, full truck record", "units": dict(IN_LB), "trucks": [plan["truck"]],
              "active_truck_id": plan["truck"]["id"], "lines": ls, "settings": s, "plans": [plan], "remaining": [],
              "import_info": None}
        print("  full truck: structures", len(plan["truck"]["structures"]), "warnings", len(plan["warnings"]),
              "unplaced", len(plan["unplaced"]), "valid", plan["valid"])
        add("truck-with-everything", ft, None, IN_LB, {plan["id"]: picture})
        add("truck-with-everything-metric", ft, None, CM_KG, None)
        hand = roundtrip(ft)
        hand["plans"][0]["truck"].update(verified=False, preset=None, max_payload_kg=None, door_width_cm=None,
                                         door_height_cm=None, name="")
        add("truck-entered-by-hand", hand, None, IN_LB, None)
    except Exception as e:  # noqa: BLE001
        print("  full truck failed:", type(e).__name__, e)
        raise

    # ---- nothing fits; freight left for every reason
    plan, ls, s = plan_for(M.truck("box_26"), [M.line("HUGE", 900.0, 300.0, 300.0, 3, 50.0),
                                               M.line("TALL", 100.0, 100.0, 400.0, 2, 50.0)])
    empty = {"name": "Nothing fits", "units": dict(IN_LB), "trucks": [plan["truck"]], "active_truck_id": plan["truck"]["id"],
             "lines": ls, "settings": s, "plans": [plan], "remaining": [], "import_info": None}
    print("  nothing fits: placements", len(plan["placements"]), "unplaced", [x["reason"] for x in plan["unplaced"]])
    add("empty-plan", empty, None, IN_LB, {plan["id"]: picture})
    add("empty-plan-metric", empty, None, CM_KG, None)

    reasons = roundtrip(small)
    extra = []
    for i, key in enumerate(list(P.UNPLACED_REASONS) + ["made_up", None]):
        line = P.normalize_line(M.line(f"R{i:02d}", 50.0 + i, 40.0, 30.0, 3 + i, None if i % 3 == 0 else 9.5,
                                       destination=f"Dock {i}", order_number=f"SO-{i}"))
        if i % 4 == 1:
            line["length_cm"] = None
        extra.append(line)
        reasons["remaining"].append({"line_id": line["id"], "count": i + 1, "reason": key,
                                     "reason_text": "" if i % 2 else f"Recorded text {i}"})
    reasons["lines"] += extra
    reasons["remaining"] += [{"line_id": "f-nobody", "count": 4, "reason": "does_not_fit", "reason_text": "gone"},
                             {"line_id": extra[0]["id"], "count": 0, "reason": "does_not_fit", "reason_text": "zero"},
                             {"line_id": "f-BOX", "count": 5, "reason": "does_not_fit", "reason_text": "is planned"}]
    plan0 = reasons["plans"][0]
    plan0["unplaced"] = [{"line": i % len(plan0["lines"]), "count": i + 1, "reason": key,
                          "reason_text": P.UNPLACED_REASONS[key]} for i, key in enumerate(P.UNPLACED_REASONS)]
    add("every-reason", reasons, None, IN_LB, None)
    add("every-reason-metric", reasons, None, CM_KG, {pid: picture})
    part = roundtrip(small)
    part["plans"][0]["placements"] = [p for p in part["plans"][0]["placements"] if p["unit"] % 2]
    part["plans"][0]["unit_offsets"] = [10, 0, 5]
    part["plans"][0]["unplaced"] = [{"line": 1, "count": 12, "reason": "no_space", "reason_text": "No room left."}]
    add("units-left-with-offsets", part, None, IN_LB, None)

    # ---- a plan that failed its checks, many warnings
    bad = roundtrip(small)
    bad["plans"][0]["placements"][2]["x"] += 30
    bad["plans"][0]["valid"] = True
    bad = report_project(bad)
    print("  moved plan valid:", bad["plans"][0]["valid"], "warnings", len(bad["plans"][0]["warnings"]))
    add("invalid-plan", bad, None, IN_LB, {bad["plans"][0]["id"]: picture})
    add("invalid-plan-metric", bad, None, CM_KG, None)
    many = roundtrip(small)
    base = many["plans"][0]["warnings"][:1] or [{"severity": "warning", "code": "x", "message": "m", "step": None}]
    many["plans"][0]["warnings"] = [
        {**base[0], "severity": ("info", "warning", "error")[i % 3], "code": f"code_{i}", "message": f"Warning number {i}: "
         + "something to look at " * (1 + i % 4), "step": i if i % 2 else None} for i in range(150)]
    add("many-warnings", many, None, IN_LB, None)

    # ---- awkward text
    for seed in (1, 2, 3):
        add(f"awkward-text-{seed}", spoil(small, seed), None, IN_LB if seed != 2 else CM_KG, {pid: picture})
    add("awkward-text-multi", spoil(multi, 4), None, CM_KG, None)
    odd = roundtrip(small)
    odd["plans"][0]["lines"][0]["sku"] = None
    odd["plans"][0]["lines"][1]["destination"] = None
    odd["plans"][0]["lines"][1]["delivery_stop"] = None
    odd["plans"][0]["lines"][2]["order_number"] = 12345
    odd["plans"][0]["lines"][2]["category"] = 1.5
    odd["plans"][0]["lines"][2]["name"] = True
    odd["plans"][0]["summary"]["strategy"] = ""
    odd["plans"][0]["summary"]["usable_volume_m3"] = 100
    odd["plans"][0]["summary"]["loaded_volume_m3"] = 1234
    add("odd-values", odd, None, CM_KG, None)
    add("odd-values-imperial", odd, None, IN_LB, None)
    for bad_text, label in (("control \x01 character", "control-character"),):
        ctl = roundtrip(small)
        ctl["plans"][0]["lines"][0]["name"] = bad_text
        add(f"text-{label}", ctl, None, IN_LB, None)
    long = roundtrip(small)
    long["plans"][0]["lines"][0]["name"] = "L" * 40000
    long["plans"][0]["lines"][1]["name"] = "carriage\rreturn\r\nand more"
    add("text-very-long", long, None, IN_LB, None, keep_pdf=False)

    # ---- larger loads from the original's own manifests
    for label, manifest, truck_key in (("realistic-150", M.realistic(150), "dry_van_53"), ("parcels-200", M.parcels(200), "box_26"),
                                       ("cartons", M.cartons_only(), "pup_28")):
        plan, ls, s = plan_for(M.truck(truck_key), manifest)
        proj = {"name": label, "units": dict(IN_LB), "trucks": [plan["truck"]], "active_truck_id": plan["truck"]["id"],
                "lines": ls, "settings": s, "plans": [plan], "remaining": [], "import_info": None}
        add("load-" + label, proj, None, IN_LB if label != "cartons" else CM_KG, {plan["id"]: picture},
            keep_pdf=label != "cartons")
    return names, samples


# -------------------------------------------------------------------------------- pallets
def pallet_case(name: str, project: dict, units=None, extra_pages=()) -> dict:
    project = roundtrip(project)
    views = W.views(project)
    case = {"name": name, "project": keep_project(project), "units": units,
            "stack_capacity": outcome(lambda: {"list": [palletize.stack_capacity(project, p, v)
                                                       for p, v in zip(project["pallets"], views)]}),
            "results": outcome(lambda: {"value": loadplan.results(copy.deepcopy(project))})}
    case = roundtrip(case)
    case["xlsx"] = outcome(lambda: xlsx_describe.describe(exports.pallets_xlsx_bytes(copy.deepcopy(project), units)))
    pages = [{"what": "labels"}, {"what": "loading"}, {"what": "anything else"}]
    labels = [p["label"] for p in project["pallets"]]
    if labels:
        pages.append({"what": "labels", "labels": [labels[0].lower(), "  " + labels[-1].upper() + " "]})
        pages.append({"what": "labels", "labels": labels[1::2] + ["NOT-THERE"]})
    pages.append({"what": "labels", "labels": ["NOT-THERE"]})
    pages.append({"what": "labels", "labels": []})
    for c in project["consolidations"]:
        pages.append({"what": "transfers", "plan_id": c["id"]})
    pages.append({"what": "transfers", "plan_id": "c-unknown"})
    pages.append({"what": "transfers"})
    pages += list(extra_pages)
    out = []
    for page in pages:
        r = outcome(lambda: {"text": exports.pallets_html(copy.deepcopy(project), page["what"], units,
                                                           labels=page.get("labels"), plan_id=page.get("plan_id"))})
        out.append({**page, **r})
    case["pages"] = out
    write_gz(OUT / "pallets" / (name + ".json.gz"), case)
    return case


def prepared(raw: dict) -> dict:
    project = W.prepare(raw)
    palletize.refresh(project)
    return project


def part_pallets():
    names = []

    def add(name, project, units=None, **k):
        case = pallet_case(name, project, units, **k)
        names.append(name)
        bad = [f"{p['what']}:{p.get('error') or p.get('crash')}" for p in case["pages"] if "text" not in p]
        x = case["xlsx"]
        print(f"  {name}: pallets {len(project['pallets'])}, consolidations {len(project['consolidations'])}, plan "
              f"{bool(project['load'].get('plan'))}, workbook {'ok' if 'sheets' in x else x}; not printed: {len(bad)}")

    index = json.loads((STORED / "index.json").read_text(encoding="utf-8"))
    for n, entry in enumerate(index, start=1):
        raw = json.loads((STORED / entry["file"]).read_bytes().decode("utf-8-sig"))
        try:
            project = prepared(raw)
        except Exception as e:  # noqa: BLE001
            print("  skipped", entry["name"], type(e).__name__, e)
            continue
        if not project["pallets"] and n not in (4,):
            continue
        add(f"stored-{n:02d}", project, project.get("units") or IN_LB)

    # ---- an order book in every state, with and without an approved plan
    p = S.mixed_manifest()
    add("mixed-no-plan", prepared(p), IN_LB)
    p = S.act(p, type="set_packed", line_ids=["f-D"], qty=9)
    p = S.act(p, type="pallet_update", label="PLT-001", patch={"barcode": "000123456", "note": "Keep dry <1> & \"2\"",
                                                               "destination": "Dayton, OH"})
    p = S.act(p, type="pallet_update", label="PLT-002", patch={"barcode": "plt 2/a+b%$.-", "note": "caf\u00e9 \u2013 na\u00efve"})
    p = S.act(p, type="pallet_update", label="PLT-003", patch={"barcode": "not_a_code39!", "stackable": False})
    p = S.act(p, type="pallet_exception", label="PLT-004", reason="damaged")
    approved = S.plan(p)
    add("mixed-approved", prepared(approved), IN_LB)
    add("mixed-approved-metric", prepared(approved), CM_KG)
    record = approved["load"]["plan"]
    loaded = approved
    for u in [u for u in record["units"] if u["placed"] and not u.get("forecast")][:2]:
        try:
            loaded = S.act(loaded, type="confirm_load", label=u["label"])
        except Exception as e:  # noqa: BLE001
            print("   confirm_load refused:", e)
    add("mixed-partly-loaded", prepared(loaded), {"length": "ft", "weight": "lb"})
    for mode in ("by_truck", "by_packed"):
        try:
            q = S.act(p, type="load_mode", mode=mode)
            q = S.plan(q, reason="Second look \u2013 <reason> & more")
            q = S.plan(q, reason="Third version")
            add(f"mixed-mode-{mode}", prepared(q), IN_LB)
        except Exception as e:  # noqa: BLE001
            print("   load mode", mode, "failed:", type(e).__name__, e)

    # ---- uniform pallets: stacks, labels of every kind, simulated pallets
    u = S.uniform_pallets(8, top_load=500.0)
    add("uniform-stackable", prepared(S.plan(u)), IN_LB)
    u2 = S.uniform_pallets(40, top_load=None)
    add("uniform-40-unverified", prepared(S.plan(u2)), {"length": "m", "weight": "kg"})
    u3 = S.uniform_pallets(70, height_boxes=6, top_load=0.0)
    add("uniform-70-does-not-fit", prepared(S.plan(u3)), IN_LB)
    nw = S.uniform_pallets(5, box_kg=None)
    add("uniform-no-weights", prepared(S.plan(nw)), IN_LB)
    odd = S.uniform_pallets(9)
    renames = ["stra\u00dfe 1", "\u00c4B-12", "plt lower", "A/B+C%D$E.F", "X" * 40, "<b>&\"'", "\u65e5\u672c-1", "  spaced   out  ",
               "\U0001F69A-9"]
    for i, new in enumerate(renames):
        try:
            odd = S.act(odd, type="pallet_update", label=f"PLT-{i + 1:03d}", patch={"label": new})
        except Exception as e:  # noqa: BLE001
            print("   rename refused:", repr(new), e)
    add("labels-of-every-kind", prepared(odd), IN_LB)
    add("labels-of-every-kind-planned", prepared(S.plan(odd)), CM_KG)
    sim = S.build([S.line("A", 60.0, 40.0, 30.0, 12.0, 300, 300), S.line("B", 40.0, 30.0, 25.0, 6.0, 500, 420,
                                                                       destination="Akron, OH", order_number="SO-2"),
                   S.line("C", 0, 0, 0, None, 10, 10, name="No size")])
    try:
        sim = S.act(sim, type="simulate", seed=11)
        add("simulated", prepared(sim), IN_LB)
        add("simulated-planned", prepared(S.plan(sim)), IN_LB)
    except Exception as e:  # noqa: BLE001
        print("   simulate failed:", type(e).__name__, e)

    # ---- consolidations in every state and of every strategy
    for strategy in [s["key"] for s in W.STRATEGIES]:
        try:
            base = S.partial_pallets(seed=5, n=8, destinations=("Columbus, OH", "Akron <OH> & \"co\""))
            plan = palletize.consolidate(base, {"all": True, "strategy": strategy})
            base["consolidations"].append(plan)
            add(f"consolidation-{strategy}-proposed", prepared(base), IN_LB)
            done = S.act(base, type="consolidation_decide", id=plan["id"], decision="approve")
            add(f"consolidation-{strategy}-approved", prepared(done), CM_KG)
            half = done
            cons = next(c for c in half["consolidations"] if c["id"] == plan["id"])
            if cons["transfers"]:
                try:
                    half = S.act(half, type="transfer_done", id=plan["id"], index=0)
                except Exception as e:  # noqa: BLE001
                    print("   one transfer:", type(e).__name__, e)
            add(f"consolidation-{strategy}-half-done", prepared(half), IN_LB)
            done = S.act(done, type="transfer_done", id=plan["id"], all=True)
            done = S.act(done, type="consolidation_confirm", id=plan["id"])
            add(f"consolidation-{strategy}-confirmed", prepared(done), IN_LB)
            add(f"consolidation-{strategy}-confirmed-planned", prepared(S.plan(done)), IN_LB)
            base2 = S.partial_pallets(seed=9, n=5)
            plan2 = palletize.consolidate(base2, {"all": True, "strategy": strategy})
            base2["consolidations"].append(plan2)
            rejected = S.act(base2, type="consolidation_decide", id=plan2["id"], decision="reject")
            add(f"consolidation-{strategy}-rejected", prepared(rejected), IN_LB)
        except Exception as e:  # noqa: BLE001
            print("   consolidation", strategy, "failed:", type(e).__name__, e)

    # ---- nothing at all
    add("no-pallets", prepared(S.build([S.line("A", 60.0, 40.0, 30.0, 12.0, 10)])), IN_LB)
    add("no-freight", prepared(S.build([])), None)
    add("no-name", prepared({**S.build([S.line("A", 60.0, 40.0, 30.0, 12.0, 10)], [S.pallet("P1", {"A": 4})]), "name": ""}),
        {"length": "mm", "weight": "kg"})
    return names


def main():
    parts = sys.argv[1:] or ["metrics", "functions", "truck", "pallets"]
    if not sys.argv[1:] and OUT.exists():
        shutil.rmtree(OUT)
    OUT.mkdir(parents=True, exist_ok=True)
    index = json.loads((OUT / "index.json").read_text(encoding="utf-8")) if (OUT / "index.json").exists() else {}
    if "metrics" in parts:
        part_metrics()
    if "functions" in parts:
        part_functions()
    if "truck" in parts:
        names, samples = part_truck()
        index["truck"] = names
        index["pdf"] = list(PDF_KEPT)
    if "pallets" in parts:
        index["pallets"] = part_pallets()
    index["clock"] = "2026-01-31 09:05"
    write_json(OUT / "index.json", index)
    total = sum(f.stat().st_size for f in OUT.rglob("*") if f.is_file())
    print("written:", {k: len(v) for k, v in index.items() if isinstance(v, list)}, f"{total / 1e6:.2f} MB")


if __name__ == "__main__":
    main()
