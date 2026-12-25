# Exports notes

`com.warehousecube.io.Exports` is `src/wcapp/exports.py` of the original: everything that leaves
the program as a file or as a page to print. Two helpers in the same package do the file formats:
`ExportsXlsx` (workbooks, Apache POI) and `ExportsPdf` (the PDF report, OpenPDF). The API layer
calls `Exports` only.

## What the API layer calls

All methods are static. `project` is the project document (`Map<String, Object>`), `units` is
`{"length": in|ft|cm|mm|m, "weight": lb|kg}` (null, or anything else in it, means in / lb).
None of them changes the project.

| Method | Returns | Original |
|---|---|---|
| `byte[] csvBytes(project, planIds, units)` | UTF-8 with a byte order mark, lines end `\r\n`, one row per unit of freight | `csv_bytes` |
| `byte[] xlsxBytes(project, planIds, units)` | workbook: Summary, Truck information, Loading instructions, Freight units, Not loaded, Validation, Warnings | `xlsx_bytes` |
| `byte[] pdfBytes(project, planIds, units, images)` | PDF, letter landscape | `pdf_bytes` |
| `String printHtml(project, planIds, units, images)` | a complete HTML page | `print_html` |
| `byte[] palletsXlsxBytes(project, units)` | workbook: Pallets, Contents, Freight status, Results, Load plan, Transfers | `pallets_xlsx_bytes` |
| `String palletsHtml(project, what, units)` | a complete HTML page | `pallets_html` |
| `String palletsHtml(project, what, units, labels, planId)` | the same, with a choice of labels or of a consolidation plan | `pallets_html` |

* `planIds`: null or an empty list for every plan of the project, otherwise a list of plan ids;
  ids that are not in the project are ignored. Plans come in the order of their load numbers.
* `images`: null, or a map from plan id to the trailer picture as a data URL
  (`data:image/png;base64,...`). Data that is not a picture gives the line
  "(The trailer picture could not be read.)" in the PDF.
* `what`: `"loading"` (the steps of the approved pallet loading plan), `"transfers"` (the transfer
  list of the consolidation `planId`), anything else: the pallet labels, of the pallets named in
  `labels` (a list; matched without regard to case and surrounding blanks) or of all.
* File names, the "safe name" of a project and the PNG export are the API layer's, as in the
  original (`api.py`).

The project must be prepared as the original's API prepares it before a report: for the truck
reports the checked project (`Storage.cleanProject(..., recheck = true)`), for the pallet
reports `Warehouse.prepare` followed by `Palletize.refresh`.

### Errors

* `IllegalArgumentException` with a text for the user, the original's `ValueError`:
  "There is no loading plan to export. Optimize the load first.",
  "There is no approved pallet loading plan to print.",
  "That consolidation plan is not in the project.",
  "There is no pallet with boxes to print a label for."
* Any other exception is a breakdown, as in the original (there it is not a user error either):
  a plan without a key the report needs (`NoSuchElementException`), text with a control
  character in a workbook, a trailer picture that is cut short, a block of the PDF report that
  does not fit on any page (a single table row taller than a page), an unwired `Exports`.

## What is handed in

* **The clock.** `Exports.clock` is a `Supplier<LocalDateTime>` (public, default
  `LocalDateTime::now`). The reports print it as `yyyy-MM-dd HH:mm`, local time. A test sets
  `Exports.clock = () -> LocalDateTime.of(2026, 1, 31, 9, 5, 7)`; the reference was recorded with
  that time.
* **The results of the pallet loading module.** `Exports.wire(Exports.LoadResults)` must be
  called once at start-up, with the Java form of `loadplan.results(project)`
  (`Map<String, Object> of(Map<String, Object> project)`), e.g. `Exports.wire(LoadPlan::results)`.
  The pallet loading module is built on top of this one, so it cannot be called from here
  directly. Only `palletsXlsxBytes` needs it; without it that method throws
  `IllegalStateException`.
* Called directly: `Planner.UNPLACED_REASONS`, `Warehouse` (views, labels, lines, exceptions,
  unit assignments), `Palletize.stackCapacity`, `Storage.APP_VERSION` (the version printed on
  the reports).

## Other public members

`CM_PER`, `KG_PER`, `LEN_DECIMALS`, `DISCLAIMER`, `PALLET_DISCLAIMER`, `TURN`, `STEP_HEADER`,
`LOAD_HEADER`; `Units` (`len`, `wt`, `vol`, `volUnit`, `lenText`, `wtText`, `volText`, `dims`);
`pct`; `selectedPlans`, `truckRows`, `summaryRows`, `lineOf`, `positionText`, `unitRows`,
`unplacedRows`, `stepRows` (the rows of the reports, for a caller that wants them without a
file).

## How the files compare with the original's

* **CSV and the HTML pages** (print page, pallet labels with their Code 39 barcodes, loading
  steps, transfer lists) are the same characters.
* **Workbooks** have the same sheets in the same order and, in every cell, the same value of the
  same type with the same look (fonts, fill, wrapping, number format), the same column widths and
  frozen panes. Inside the file they differ: text is kept in the shared string table (the
  original writes it into the cells), and the document properties (creator, dates) are POI's.
  A carriage return in text becomes a line feed, which is what a reader finds in the original's
  file as well. Text that starts with `=` becomes a formula and `#N/A`-like text an error value,
  as in the original.
* **The PDF** has the same pages: the same lines of text at the same places in the same fonts,
  sizes and colours, the same shaded rows, ruled lines and pictures. `ExportsPdf` lays the pages
  out itself (line breaking with the widths of the standard Helvetica fonts, tables that break
  between rows and repeat their header) and draws them through OpenPDF. Known differences:
  * the file itself is OpenPDF's (object layout, producer, dates; the text of a paragraph is
    written in one piece where the original writes it in several, and the ruled lines of a
    table in a different order);
  * the trailer picture is embedded by OpenPDF, which reads PNG, JPEG, GIF, BMP and TIFF; other
    formats the original's imaging library can read (WebP, for one) give
    "(The trailer picture could not be read.)". The program itself only hands in PNG;
  * a soft hyphen in a text that also contains one of `& < > " '` is dropped without the line
    being allowed to break there (in text without those characters it breaks as in the original);
  * the titles of the columns are black and regular on the blue header row, as in the original.

## Reference data and checks

* `parity/make_io_exports_golden.py` writes `src/test/resources/golden/io/exports/` from the
  original (and `src/main/resources/com/warehousecube/io/pdf-metrics.txt`, the character widths
  and codes of the standard PDF fonts). `parity/xlsx_describe.py` and `parity/pdf_describe.py`
  are the descriptions of workbooks and PDF files it stores.
* `Exports*Test` (JUnit): `ExportsFunctionsTest`, `ExportsTruckTest`, `ExportsPalletsTest`.
* `parity/check_io_exports_cross.py <folder>` reads the files the Java program wrote
  (`com.warehousecube.io.ExportsCrossCheck <folder>`, in the test sources) with the original
  side's tools and compares them with the original's; see the top of that script.
