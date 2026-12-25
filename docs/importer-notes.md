# Importer notes

`com.warehousecube.io.Importer` turns a customer's freight list (`.xlsx`, `.xlsm`, `.xls`,
`.csv`, `.tsv`, `.txt`) into freight lines and, where the file names pallets, pallets. Nothing
reaches the project until `commit`. Everything is static except the session object
`Importer.Import`. Documents are `LinkedHashMap` / `ArrayList` with `Long`, `Double`, `Boolean`,
`String` and `null`, key order as listed here.

## Classes

| Class | Visibility | What it does |
|---|---|---|
| `Importer` | public | Constants, the session `Import`, `readFile`, `suggestMapping`, `parseSize`, `assemble`, `publicResult`, the templates |
| `ImporterText` | package | Whitespace, trimming, case folding (table `casefold.txt`), whole-number texts |
| `ImporterCsv` | package | Decoding of text files, delimiter detection, the row reader |
| `ImporterXlsx` | package | Reader of `.xlsx`/`.xlsm` (stored values, date and duration formats, sheet states) |
| `ImporterDates` | package | Serial numbers to dates, times and durations, and their texts |
| `ImporterXls` | package | Reader of `.xls` (POI HSSF) |
| `ImporterTemplate` | package | The template workbook (POI XSSF) |

## Errors

* `Importer.ImportFailure extends IllegalArgumentException` — every refusal with a reason for the
  user. The API layer should treat it as a user error and show `getMessage()` unchanged.
* `CsvIo.FormatError` — a text file the row reader cannot split (a bare carriage return inside an
  unquoted field, a field longer than 131072 characters). Not an `ImportFailure`; the reference
  application lets this one through as an unexpected error too.
* A workbook whose cells are malformed (a number cell holding text, an impossible ISO date, a
  cell reference without a column) fails with a plain `IllegalArgumentException`,
  `ArithmeticException` or `IndexOutOfBoundsException`, again as in the reference application,
  where these are not user errors either. Messages of the first two kinds are the same texts.

## Session: `Importer.Import`

```java
Import imp = new Import(String filename, byte[] data);   // reads the file, picks the first readable sheet
imp.apply(Map<String, Object> opts);                     // takes over the user's choices
Map<String, Object> preview = imp.analyse();             // full result, with the internal keys
Map<String, Object> done = imp.commit(boolean skipInvalid);
```

Fields: `token` (`imp-` + 12 hex digits, random), `filename`, `sheets`
(`Map<String, Table>`, in workbook order; one entry with the name `""` for text files), `sheet`
(name of the chosen one), `mapping` (per sheet: field → column or `null`), `lengthUnit`,
`weightUnit` (`null` until chosen), `overrides` (`Map<Long, Map<String, String>>`: row number →
field → corrected text).

The constructor throws `ImportFailure` when the file cannot be read at all or no sheet is
readable (the message of the first unreadable sheet, or "The workbook has no visible sheet.").

`apply(opts)` reads these keys, each only when present and not `null`:

| Key | Value | Notes |
|---|---|---|
| `sheet` | sheet name | another sheet clears the overrides; unknown or unreadable → `ImportFailure` |
| `mapping` | `{field: column or null}` | unknown field or column → `ImportFailure`; a column given to a second field is taken from the first |
| `length_unit` | `in`, `ft`, `cm`, `mm`, `m` | anything else → `ImportFailure` |
| `weight_unit` | `lb`, `kg` | anything else → `ImportFailure` |
| `overrides` | `{row: {field: text}}` | row keys may be numbers or number texts; replaces the previous overrides |

The API methods of the reference application map to:

| Method | Calls |
|---|---|
| `import_open` | `new Import(filename, bytes)`, keep it by `token`, `apply(p)`, return `Importer.publicResult(imp.analyse())` |
| `import_preview` | look up by `token`, `apply(p)`, return `Importer.publicResult(imp.analyse())` |
| `import_commit` | look up by `token`, `apply(p)`, return `imp.commit(truthy(p.skip_invalid))` |
| `template` | `Importer.templateCsv(units)` or `Importer.templateXlsx(units)` (`units`: `"metric"`, anything else is imperial) |

`publicResult` is the reference application's `public`; the name differs because `public` is a
reserved word. It returns a copy without the keys that start with `_`.

## Preview document (`analyse`)

```
ok                    true
token                 "imp-…"
filename              as given
sheets                [names of all sheets]            ([] for a text file)
sheet                 chosen sheet, null for a text file
unreadable_sheets     {name: reason}
columns               [column names of the chosen sheet]
mapping               {field: column or null}, all 31 fields in the order of FIELDS
fields                Importer.FIELDS: [{key, label, required, group}]
length_unit           unit in use or null
weight_unit           unit in use or null
length_unit_source    "user" | "header" | "cells" | null   (where the unit comes from)
weight_unit_source    likewise
needs                 [what is still to be settled: "mapping", "length_unit", "weight_unit"]
missing_required      [labels of required fields without a column]
summary               {records, units, valid, invalid, attention, volume_m3, known_weight_kg,
                       missing_weight_records, duplicate_records}
rows                  [{row, status ("ok" | "warning" | "error"), values, raw, errors, warnings}];
                      errors and warnings: [{field, column, value, message}]
                      at most MAX_ROWS_SHOWN (2000)
rows_truncated        true when rows were left out
issues                [{row, field, severity ("error" | "warning"), message}], at most MAX_ISSUES (500)
issues_truncated      true when issues were left out
_lines                normalised lines of the valid rows   (internal; removed by publicResult)
_valid_rows           their row numbers                    (internal)
_grouped              true when the file is a packing manifest (internal)
```

`values` of a row is a freight line as `Planner.normalizeLine` gives it, without `id`, plus
`source_row`, `order_line`, `qty_packed`, `pallet_label`, `pallet_barcode`, `pallet_complete`.
`raw` holds the cell texts of the mapped fields. Whole quantities are `Long`; a whole number
beyond the range of `Long` arrives as `BigInteger`, as `Values.whole` produces it. Sizes and
weights are `Double`, converted to cm and kg.

## Import document (`commit`)

```
ok             true
lines          [freight lines, each with a new id from Planner.newLineId()]
pallets        [{label, barcode, source: "imported", contents: [{line_id, count}], packing_status}]
notes          [texts about what was merged or adjusted]
import_info    {filename, sheet, imported_at (UTC, "2026-01-31T12:00:00+00:00"), length_unit,
                weight_unit, records}
skipped_rows   [row numbers left out because they were invalid]
summary        Planner.linesSummary of the lines
```

`commit(false)` throws `ImportFailure` when a unit is still to be chosen, a required field has no
column, or any row is invalid ("… rows are invalid …"); `commit(true)` leaves the invalid rows
out and throws only when no valid row remains.

## Single functions

```java
Map<String, Table> Importer.readFile(String filename, byte[] data)
Map<String, String> Importer.suggestMapping(List<String> columns)      // all fields, null where no column fits
String Importer.headerUnit(String column, Map<String, List<String>> words)
Map<String, Object> Importer.parseSize(String text)                     // {dims, unit, note, problem}
List<Object> Importer.groupKey(Map<String, Object> line)                // null when the line has no order line
Importer.Assembled Importer.assemble(List<Map<String, Object>> rows, boolean grouped)  // lines, pallets, notes
Map<String, Object> Importer.publicResult(Map<String, Object> result)
Importer.TemplateTable Importer.templateTable(String units[, boolean examples])        // header, rows
byte[] Importer.templateCsv(String units)
byte[] Importer.templateXlsx(String units[, boolean examples[, List<List<Object>> extraRows]])
```

`Importer.Table` has `columns`, `rows` (texts), `numbers` (row numbers in the file), `failure`
and `ok()`. Constants: `LENGTH_TO_CM`, `WEIGHT_TO_KG`, `MAX_ROWS` (20000), `MAX_ROWS_SHOWN`,
`MAX_ISSUES`, `MAX_FILE_BYTES` (60 MB), `MAX_UNZIPPED` (300 MB), `FIELDS`, `FIELD_KEYS`,
`LENGTH_FIELDS`, `WEIGHT_FIELDS`, `TEMPLATE_COLUMNS`, `EXAMPLE_ROWS`. The reference application
publishes `FIELDS` as `import_fields` and `MAX_ROWS` as `limits.max_import_rows` in its state.

## Reading workbooks

`.xlsx` and `.xlsm` are read by the importer's own reader, not by POI, because the texts of the
cells have to be the ones the reference application shows: whole numbers without a decimal
point, dates as `2024-01-15` or `2024-01-15 13:30:05`, durations, the 1904 date system, the
stored result of a formula, hidden and very hidden sheets left out, the sheet's declared
dimension deciding how many columns a row has.

`.xls` goes through POI HSSF. Known differences from the reference application, none of which
can be closed with POI:

* The reason given for a damaged `.xls` (cut short, encrypted, older than Excel 97) is POI's, so
  the middle of the message "The .xls workbook could not be opened: …. Save it as .xlsx and try
  again." differs. Its beginning and end are the same. Data that is not a compound document at
  all gives the same text as the reference.
* A chart sheet in an `.xls` may be listed as a sheet that is empty.

Malformed XML inside an `.xlsx` is refused with the same frame ("The workbook could not be
opened: …") but with the Java parser's reason.

## Tests

`parity/make_io_importer_golden.py` builds the input files and records what the reference
application does with them (`src/test/resources/golden/io/importer`). `ImporterReferenceTest`
replays every case, `ImporterFunctionsReferenceTest` covers the tables and single functions,
`ImporterTemplateTest` writes the template workbooks and has the reference application's
workbook library read them back and compare them with its own (skipped when the reference
application is not checked out next to this repository). Re-running the generator rewrites the
`.xlsx` inputs with new timestamps inside; their content is the same.
