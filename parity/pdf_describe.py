"""A small reader of the PDF reports, enough to describe them: the pages in order, their size,
the text of every page in the order it is drawn, and the pictures placed on the page.

It reads files written with a classic cross-reference table and plain (not object-stream)
objects, which is what both the original report writer and the Java one produce. It is used by
``make_io_exports_golden.py`` and ``check_io_exports_cross.py`` because the original's virtual
environment has no PDF reader.

Text is decoded by font: the Latin text fonts as Windows-1252, Symbol and ZapfDingbats through
the tables of the original's PDF library. A new line starts whenever the text position is moved
between two pieces of text.
"""

from __future__ import annotations

import base64
import re
import zlib

import reportlab.pdfbase.pdfmetrics  # noqa: F401 - registers the "symbol" and "zapfdingbats" codecs

_OBJ = re.compile(rb"(\d+)\s+(\d+)\s+obj\b")
_WS = b" \t\r\n\x0c\x00"
_DELIM = b"()<>[]{}/%"


class Ref:
    def __init__(self, n):
        self.n = n

    def __repr__(self):
        return f"Ref({self.n})"


class Name(str):
    pass


class Op(str):
    pass


class Tokens:
    def __init__(self, data: bytes, pos: int = 0):
        self.d, self.p = data, pos

    def skip(self):
        d = self.d
        while self.p < len(d):
            c = d[self.p:self.p + 1]
            if c in (b" ", b"\t", b"\r", b"\n", b"\x0c", b"\x00"):
                self.p += 1
            elif c == b"%":
                while self.p < len(d) and d[self.p:self.p + 1] not in (b"\r", b"\n"):
                    self.p += 1
            else:
                break

    def value(self):
        """The next object: a number, name, text, list, dictionary, reference or operator; None at the end."""
        self.skip()
        d = self.d
        if self.p >= len(d):
            return None
        c = d[self.p:self.p + 1]
        if c == b"/":
            self.p += 1
            start = self.p
            while self.p < len(d) and d[self.p] not in _WS and d[self.p] not in _DELIM:
                self.p += 1
            raw = d[start:self.p]
            raw = re.sub(rb"#([0-9A-Fa-f]{2})", lambda m: bytes([int(m.group(1), 16)]), raw)
            return Name(raw.decode("latin-1"))
        if c == b"(":
            return self.literal()
        if d[self.p:self.p + 2] == b"<<":
            self.p += 2
            out = {}
            while True:
                self.skip()
                if d[self.p:self.p + 2] == b">>":
                    self.p += 2
                    return out
                key = self.value()
                out[str(key)] = self.value()
        if c == b"<":
            end = d.index(b">", self.p)
            hexa = re.sub(rb"\s", b"", d[self.p + 1:end])
            self.p = end + 1
            if len(hexa) % 2:
                hexa += b"0"
            return bytes.fromhex(hexa.decode("ascii"))
        if c == b"[":
            self.p += 1
            out = []
            while True:
                self.skip()
                if d[self.p:self.p + 1] == b"]":
                    self.p += 1
                    return out
                out.append(self.value())
        m = re.compile(rb"(\d+)\s+(\d+)\s+R(?![A-Za-z0-9])").match(d, self.p)
        if m:
            self.p = m.end()
            return Ref(int(m.group(1)))
        m = re.compile(rb"[+-]?(\d+\.?\d*|\.\d+)").match(d, self.p)
        if m:
            self.p = m.end()
            text = m.group(0)
            return float(text) if b"." in text else int(text)
        start = self.p
        while self.p < len(d) and d[self.p] not in _WS and d[self.p] not in _DELIM:
            self.p += 1
        if self.p == start:
            self.p += 1
        word = d[start:self.p].decode("latin-1")
        return {"true": True, "false": False}.get(word, Op(word)) if word != "null" else Op("null")

    def literal(self) -> bytes:
        d = self.d
        self.p += 1
        out = bytearray()
        depth = 1
        while True:
            c = d[self.p]
            self.p += 1
            if c == 0x5C:
                n = d[self.p]
                self.p += 1
                if n in b"nrtbf":
                    out.append({ord("n"): 10, ord("r"): 13, ord("t"): 9, ord("b"): 8, ord("f"): 12}[n])
                elif 0x30 <= n <= 0x37:
                    digits = bytes([n])
                    while len(digits) < 3 and 0x30 <= d[self.p] <= 0x37:
                        digits += bytes([d[self.p]])
                        self.p += 1
                    out.append(int(digits, 8) & 0xFF)
                elif n == 13:
                    if d[self.p] == 10:
                        self.p += 1
                elif n == 10:
                    pass
                else:
                    out.append(n)
            elif c == 0x28:
                depth += 1
                out.append(c)
            elif c == 0x29:
                depth -= 1
                if depth == 0:
                    return bytes(out)
                out.append(c)
            else:
                out.append(c)


class Pdf:
    def __init__(self, data: bytes):
        self.data = data
        self.objects: dict[int, object] = {}
        self.streams: dict[int, bytes] = {}
        for m in _OBJ.finditer(data):
            n = int(m.group(1))
            t = Tokens(data, m.end())
            try:
                v = t.value()
            except Exception:  # noqa: BLE001 - bytes inside a stream that look like an object
                continue
            self.objects[n] = v
            t.skip()
            if isinstance(v, dict) and data[t.p:t.p + 6] == b"stream":
                start = t.p + 6
                if data[start:start + 2] == b"\r\n":
                    start += 2
                elif data[start:start + 1] in (b"\n", b"\r"):
                    start += 1
                self.streams[n] = (start, v)
        m = re.search(rb"/Root\s+(\d+)\s+\d+\s+R", data)
        self.root = self.objects[int(m.group(1))]

    def get(self, v):
        while isinstance(v, Ref):
            v = self.objects.get(v.n)
        return v

    def stream(self, ref) -> bytes:
        start, d = self.streams[ref.n]
        length = self.get(d.get("Length"))
        raw = self.data[start:start + length]
        filters = self.get(d.get("Filter")) or []
        if not isinstance(filters, list):
            filters = [filters]
        for f in filters:
            f = str(self.get(f))
            if f in ("ASCII85Decode", "A85"):
                raw = base64.a85decode(raw.strip(), adobe=raw.strip().startswith(b"<~"))  if raw.strip().startswith(b"<~") \
                    else base64.a85decode(raw.strip()[:-2] if raw.strip().endswith(b"~>") else raw.strip())
            elif f in ("FlateDecode", "Fl"):
                raw = zlib.decompress(raw)
            else:
                raise ValueError("filter " + f)
        return raw

    def pages(self) -> list[dict]:
        out = []

        def walk(node, inherited):
            node = self.get(node)
            here = dict(inherited)
            for k in ("MediaBox", "Resources", "Rotate"):
                if k in node:
                    here[k] = node[k]
            if str(node.get("Type")) == "Pages":
                for kid in self.get(node["Kids"]):
                    walk(kid, here)
            else:
                out.append({**here, **node})

        walk(self.root["Pages"], {})
        return out


def _decoder(pdf: Pdf, font) -> str:
    font = pdf.get(font) or {}
    base = str(pdf.get(font.get("BaseFont")) or "")
    if "Symbol" in base:
        return "symbol"
    if "ZapfDingbats" in base:
        return "zapfdingbats"
    return "cp1252"


def _page_text(pdf: Pdf, page: dict) -> tuple[list[str], int, list[str]]:
    """(lines of text, pictures drawn, fonts used) of one page."""
    res = pdf.get(page.get("Resources")) or {}
    fonts = {k: (_decoder(pdf, v), str(pdf.get((pdf.get(v) or {}).get("BaseFont"))))
             for k, v in (pdf.get(res.get("Font")) or {}).items()}
    xobjects = pdf.get(res.get("XObject")) or {}
    contents = page.get("Contents")
    refs = pdf.get(contents) if not isinstance(contents, Ref) or isinstance(pdf.get(contents), list) else [contents]
    data = b"\n".join(pdf.stream(r) for r in refs)
    lines: list[str] = []
    current: list[str] = []
    used: list[str] = []
    images = 0
    codec = "cp1252"
    stack: list = []

    def flush():
        if current:
            lines.append("".join(current))
            current.clear()

    def show(raw: bytes):
        current.append(raw.decode(codec, "replace"))

    t = Tokens(data)
    while True:
        v = t.value()
        if v is None:
            break
        if not isinstance(v, Op):
            stack.append(v)
            continue
        op = str(v)
        if op == "Tf":
            name = str(stack[-2])
            codec, base = fonts.get(name, ("cp1252", "?"))
            if base not in used:
                used.append(base)
        elif op == "Tj":
            show(stack[-1])
        elif op == "TJ":
            for piece in stack[-1]:
                if isinstance(piece, bytes):
                    show(piece)
        elif op in ("'", '"'):
            flush()
            show(stack[-1])
        elif op in ("Td", "TD", "T*", "Tm", "BT", "ET"):
            flush()
        elif op == "Do":
            x = pdf.get(xobjects.get(str(stack[-1])))
            if isinstance(x, dict) and str(x.get("Subtype")) == "Image":
                images += 1
        elif op == "BI":                      # an inline picture: skip its data
            end = data.index(b"EI", t.p)
            t.p = end + 2
            images += 1
        stack.clear()
    flush()
    return [s for s in lines if s.strip()], images, used


def describe(data: bytes) -> dict:
    """Pages, page sizes, text per page (a list of lines) and pictures per page."""
    pdf = Pdf(data)
    pages = []
    fonts: list[str] = []
    for page in pdf.pages():
        box = [float(x) for x in pdf.get(page["MediaBox"])]
        lines, images, used = _page_text(pdf, page)
        for f in used:
            if f not in fonts:
                fonts.append(f)
        pages.append({"size": [round(box[2] - box[0], 3), round(box[3] - box[1], 3)],
                      "rotate": int(pdf.get(page.get("Rotate")) or 0), "lines": lines, "images": images})
    info = {}
    m = re.search(rb"/Info\s+(\d+)\s+\d+\s+R", data)
    if m:
        d = pdf.objects.get(int(m.group(1))) or {}
        for k in ("Title", "Author"):
            v = pdf.get(d.get(k))
            if isinstance(v, bytes):
                info[k] = v[2:].decode("utf-16-be") if v[:2] == b"\xfe\xff" else v.decode("latin-1")
    return {"page_count": len(pages), "pages": pages, "fonts": sorted(fonts), "info": info}


def squeeze(text: str) -> str:
    """Text without any white space: what is compared between two reports, whose lines break in
    different places."""
    return re.sub(r"\s+", "", text)
