# Comparison with the earlier application

WarehouseCube 1.1.1 (this repository: Java 21, JavaFX) is a rewrite of the original WarehouseCube
application, version 1.1.1 ("the earlier application": a backend with a web interface in a
native window). The aim is the same functions with the same results, the same files and the same
wording. This document goes through the acceptance list,
[feature-checklist.md](feature-checklist.md), section by section and says for each group of
features where it is implemented and how it was checked, and then lists every known difference.

How to read it:

- **Implemented in** names the Java classes (packages under `com.warehousecube`).
- **Checked by** names the reference test or scripted check that the notes of that part
  describe. A *reference test* replays inputs recorded from the earlier application
  (`src/test/resources/golden/…`, written by the scripts in `parity/`) and compares the whole
  result. A *scripted check* drives the running interface and writes pictures for a person to
  look at.
- This document says which checks exist and what they compare, as the notes describe them. The
  results of running them are recorded in [verification.md](verification.md).
- **Not verified** means: the notes report no check, or no result, for that point. It does not
  mean that a fault is known.
- Where this document says "not verified" for a result of the automated tests, the scripted
  interface checks, the side-by-side runs of both programs or the installed program, read
  [verification.md](verification.md): it records the runs made after this document was drawn
  up (the whole test suite, all five interface checks on the program's own backend, 24 datasets
  through both programs, 10,000 units, unusable input, installing and starting the installed
  program) and lists what remains unverified.

Sources: `docs/app-notes.md`, `core-notes.md`, `engine-notes.md`, `exports-notes.md`,
`importer-notes.md`, `loadplan-notes.md`, `palletize-notes.md`, `storage-notes.md`,
`warehouse-notes.md`, `ui-guide.md`, `porting-guide.md`, the build script and the workflow.

Contents:

1. [Feature by feature](#1-feature-by-feature)
2. [Known differences](#2-known-differences)
   - [Deliberate differences](#deliberate-differences)
   - [Technical differences](#technical-differences)
   - [Limits and unverified items](#limits-and-unverified-items)
3. [Inconsistencies of the earlier application](#3-inconsistencies-of-the-earlier-application)

---

## 1. Feature by feature

Section numbers are those of the feature checklist.

### 1. Application shell

| Checklist | Implemented in | Checked by |
|---|---|---|
| 1.1 Window and start-up | `app.Launcher` (arguments, start-up failure, `errors.log`), `ui.MainApp` (window 1440 × 900, maximized, minimum 1180 × 700, title, question on closing), `ui.shell.AppShell` (boot screen, boot error) | `LauncherTest` (which argument counts as a project file); the switch `--window-test` (`app.WindowTest`); scripted check `ui.dev.ShellCheck`. The check for a missing browser runtime does not exist: see T1 |
| 1.2 Command line and file association | `app.Launcher`; `packaging/file-association.properties` (installer) | `LauncherTest`, `SelfTestTest`. The file association as installed: not verified |
| 1.3 Layout and navigation | `ui.shell.AppShell`, `SectionNav`, `Sections`, `ui.state.Store` | `SectionsTest`, `StoreTest`; `ShellCheck` |
| 1.4 Top bar | `ui.shell.TopBar`, `LogoMark` | `ShellCheck` |
| 1.5 Keyboard shortcuts | `ui.MainApp` (the window handles them, see `ui-guide.md` section 1) | Not verified by a test the notes name |
| 1.6 Unsaved changes, new, open, save | `ui.state.Store`, `ui.MainApp`; backend `app.Api` (`project_save`, `project_open`, `set_dirty`) | `StoreTest` (interface side, against a scripted backend); API sessions `project` and `desktop` (`ApiSessionsTest`) |
| 1.7 Dialogs, confirmations, toasts | `ui.kit.Modal`, `AlertModal`, `ConfirmHost`, `Toaster`, `Tip`; `ui.state.Toasts` | `ShellCheck`; pictures from `ui.dev.Snapshot` |
| 1.8 Units | `ui.lib.Units`, `Format`, `Js`; `ui.kit.UnitField` | `LibTest`, `JsTest` |
| 1.9 Theme, colours, fonts | `ui.kit.Theme`, `theme.css`, the Geist font files in the resources | Pictures (`Snapshot --theme light|dark`). Equality with the earlier application's look: not verified in the notes |
| 1.10 Drag and drop of files | `ui.MainApp` / `ui.shell.WindowHost`, `Store.takeFile` | `StoreTest`; the drop itself: not verified by a test the notes name |
| 1.11 Preferences written by the interface | `ui.state.Store`; `io.Storage.setPrefs` | `StoreTest`; `StorageFolderReferenceTest` |
| 1.12 Checks that follow every change | `ui.state.Store`; backend `check_lines`, `check_truck`, `input_hash` | `StoreTest`; API sessions `basics`, `freight` |

### 2. Screens

Every screen has a class that holds its rules and words without any control (a *model*), tested
with JUnit, and the screen itself, looked at through a scripted check. The texts are meant to be
the same, character for character, as in the earlier interface (`ui-guide.md`, section 8). The
notes do not report a text-by-text comparison of the screens: **not verified** beyond the
models' tests and the scripted checks named here.

| Checklist | Implemented in | Checked by |
|---|---|---|
| 2.1 Truck section, left panel | `ui.truck.LeftPanel`, `OptimizeStep`, `OptimizeAction`, `TruckModel`, `TruckScreens` | `TruckModelTest`; scripted check `ui.truck.TruckCheck` |
| 2.2 Add truck dialog, 2.3 Truck editor | `ui.truck.TruckDialogs`, `TruckEditor`, `StructuresEditor`; `ui.lib.Structures` | `TruckModelTest`, `TruckCheck`; backend rules: API session `basics` (saved trucks, one truck's check) |
| 2.4 Freight table dialog | `ui.freight.FreightDialog`, `FreightColumns`, `FreightRows`, `NaturalOrder` | `FreightColumnsTest`, `FreightRowsTest`, `NaturalOrderTest`; scripted check `ui.freight.FreightCheck` |
| 2.5 Import dialog | `ui.freight.ImportDialog`, `ImportModel` | `ImportModelTest`, `FreightCheck`; backend: API session `import` |
| 2.6 Truck section, centre panel (plan tabs, banners, view / instructions / adjust) | `ui.center.CenterPanel`, `Playback`, `CenterScreens`; `ui.lib.Instructions`, `History` | `CenterLogicTest`; scripted check `ui.center.CenterCheck` |
| 2.7 Truck section, results panel | `ui.truck.ResultsPanel`, `ResultsModel`, `UnplacedTable` | `ResultsModelTest`, `TruckCheck` |
| 2.8 Shared pieces of the pallet sections | `ui.wh.Labels`, `SafetyNote`, `JobProgress`, `WhError`, `PackingPill`, `LoadingPill`, `PalletViewer` | `LabelsTest`; scripted check `ui.wh.WhCheck` |
| 2.9 Freight section | `ui.freight.FreightStatusScreen`, `FreightStatusModel` | `FreightStatusModelTest`; `WhCheck` |
| 2.10 Pallets section | `ui.wh.PalletsScreen`, `PalletDetail`, `PalletsModel` | `PalletsModelTest`; `WhCheck` |
| 2.11 Consolidation section | `ui.wh.ConsolidationScreen`, `ConsolidationModel` | `ConsolidationModelTest`; `WhCheck`. One rule differs on purpose: D1 |
| 2.12 Load Planner section | `ui.wh.PlannerScreen`, `PlannerModel`, `PalletTrailer`, `PalletScene` | `PlannerModelTest`, `PalletSceneTest`; `WhCheck` |
| 2.13 Loading Mode section | `ui.wh.LoadingScreen`, `LoadingModel` | `LoadingModelTest`; `WhCheck` |
| 2.14 Results section | `ui.wh.WhResultsScreen`, `WhResultsModel` | `WhResultsModelTest`; `WhCheck` |

`WhCheck` drives the whole pallet workflow against the development server, from the import of a
manifest to the results, and writes one picture per screen and theme (`ui-guide.md`, "Pallet
workflow screens").

### 3. 3D viewer

| Checklist | Implemented in | Checked by |
|---|---|---|
| 3.1 Coordinates and scene, 3.2 Camera | `ui.viewer.SceneView`, `OrbitCamera`, `SceneData`, `ui.lib.Coords` | `ViewerLogicTest`; `CenterCheck` |
| 3.3 Truck drawing | `ui.viewer.Geometry`, `SceneData`, `Shade` | `ViewerLogicTest`; `CenterCheck` (pictures) |
| 3.4 Freight drawing and performance | `ui.viewer.Drawing`, `Geometry`, `LabelAtlas` | `ViewerLogicTest`; `ViewerBench` measures the view with 10,000 units (`ui-guide.md` quotes about 4 ms for one step of the sequence) |
| 3.5 Colour by | `ui.lib.Colors`, `ui.viewer.Palette`, `ViewerPaint` | `LibTest` |
| 3.6 Legend, layers, selection | `ui.viewer.TrailerViewer`, `Inspector` | `CenterCheck` |
| 3.7 Pictures | `ui.viewer.TrailerViewer.snapshot` / `capturePng`, `ui.lib.Capture` | Used by the API sessions' reports only as input (a picture handed in); the capture itself: not verified by a test the notes name |
| 3.8 Pallets and decks in the truck view | `ui.wh.PalletScene`, `PalletTrailer` | `PalletSceneTest`; `WhCheck` |

The 3D picture is drawn by another graphics library than before. That it shows the same
coordinates follows from the tests of the arithmetic; that it looks the same was judged from
pictures. See T15.

### 4. Backend API

| Checklist | Implemented in | Checked by |
|---|---|---|
| 4.1 Transport and envelope | `app.Backend` (the one method the interface calls), `app.Api`, `app.Args`; development transport `app.DevServer` | `ApiSessionsTest` replays the recorded sessions `basics` and `nowhere` (unknown methods, parameters that are not JSON or not an object); `ApiDevServerTest` |
| 4.2 Methods (30) | `app.Api`; file dialogs `app.Desktop`, `app.FxDesktop` | `ApiSessionsTest`: sessions `basics`, `nowhere`, `freight`, `import`, `optimize`, `multi`, `project`, `desktop`, `pallets`, `manifest`, `cancel`. Every call is compared with the earlier application's complete answer; numbers exactly. Saved files are compared too: projects as documents, CSV as text, workbooks through a description of every cell, PDF by pages, page sizes, pictures per page and text |
| 4.3 Jobs | `app.Jobs` | `JobsReferenceTest` (session `jobs`: `Jobs.prepare` and `Jobs.run` with every event); `ApiCancelTest` (a long Maximum Cube search stopped while it runs); `ApiLargeLoadTest` (10,000 units; other calls answer while the optimization runs) |
| 4.4 Warehouse answer and actions | `app.Api` (`wh_state`, `wh_apply`, `wh_import`, `wh_job_start`), `core.Warehouse`, `core.Palletize`, `core.LoadPlan` | Sessions `pallets` and `manifest`; `WarehouseReferenceTest` |

Left out of the literal comparison, because they differ from run to run: random identifiers
(matched one to one where they first appear), time stamps, `runtime_s`, `elapsed_s` and the
seconds named in a search's closing sentence (`app-notes.md`).

### 5. Data and files

| Checklist | Implemented in | Checked by |
|---|---|---|
| 5.1 Where data is stored, 5.2 Preferences, 5.3 Recent files, 5.4 Saved trucks | `io.Storage` | `StorageFolderReferenceTest`: 5 sequences, 136 calls, with the bytes of `prefs.json` and `trucks.json` compared after every step (`storage-notes.md`). Two-way check with the earlier application: `parity/check_io_storage_cross.py` with `StorageCrossCheck` |
| 5.5 Built-in truck presets | `core.Presets`, `io.Storage.presets` | `PresetsReferenceTest`; `presets.json` of the storage reference data |
| 5.6 Project file | `io.Storage` (`cleanProject`, `projectBytes`, `loadProjectBytes`); `ui.lib.Project` | `StorageProjectsReferenceTest`: 26 real project files, with what opening gives and the bytes saving gives; `StorageCasesReferenceTest`: 312 small damaged, foreign and hostile files through three entry points; `StorageFilesTest`. See T11, T12 and U1 |
| 5.7 Import formats | `io.Importer`, `ImporterCsv`, `ImporterXlsx`, `ImporterXls`, `ImporterDates`, `ImporterText` | `ImporterReferenceTest` replays every recorded case; `ImporterFunctionsReferenceTest` covers the tables and single functions. See T8 |
| 5.8 Template files | `io.Importer.templateCsv` / `templateXlsx`, `ImporterTemplate` | `ImporterTemplateTest`: the earlier application's workbook library reads the workbooks back and compares them with its own. Skipped when the earlier application is not checked out next to the repository |
| 5.9 Exports of a box-by-box plan | `io.Exports`, `ExportsXlsx`, `ExportsPdf` | `ExportsFunctionsTest`, `ExportsTruckTest`; two-way check `parity/check_io_exports_cross.py` with `ExportsCrossCheck`; API sessions `project` and `desktop`. See T6, T7 |
| 5.10 Pallet exports | `io.Exports` (`palletsXlsxBytes`, `palletsHtml`) | `ExportsPalletsTest`; API sessions `pallets`, `manifest` |

As the exports notes put it: CSV files and the pages to print (print page, pallet labels with
their Code 39 barcodes, loading steps, transfer lists) are the same characters; workbooks have
the same sheets in the same order with, in every cell, the same value of the same type with the
same look; the PDF has the same pages with the same lines of text at the same places.

### 6. Rules and calculations visible to the user

| Checklist | Implemented in | Checked by |
|---|---|---|
| 6.1 Truck rules, 6.2 Freight rules, 6.3 Optimization settings | `core.Planner` (`normalizeTruck`, `truckProblems`, `normalizeLine`, `lineProblems`, `normalizeSettings`, `inputHash`), `core.Values` | `PlannerReferenceTest` (reference files `planner_trucks`, `planner_lines`, `planner_settings`, `planner_hash`, `planner_num`, `planner_options`, `planner_constants`), compared at tolerance 0.0; `PlannerTest` holds the earlier application's own planner tests |
| 6.4 The plan and its figures, 6.5 Warnings | `core.Planner` (`planTruck`, `buildPlan`, `checkPlan`, `orientations`), `core.Checks` (the second checker); the engine: `engine.Packer`, `Optimizer`, `Verify`, `Analysis`, `Instructions`, `Models` | `PlannerPlansReferenceTest`, `ChecksReferenceTest`; engine: `PackerReferenceTest`, `OptimizerReferenceTest`, `VerifyReferenceTest`, `AnalysisReferenceTest`, `ModelsReferenceTest`, `PalletsReferenceTest`, `CsvIoReferenceTest`, `CliReferenceTest`. Reference plans use time limits (600 s for one stage, 1,500 s for Maximum Cube) that let every search finish, and the tests assert that it did |
| 6.6 Packing status and pallets | `core.Warehouse`, `core.Labels` | `WarehouseReferenceTest` (12 tests, whole documents at tolerance 0.0): 291 labels, 1,011 pallet settings, 3,185 pallet records, 21 + 7 projects, 192 single actions, 78 simulations, 11 sequences of 1,116 steps, 48 imports, 176 direct calls (`warehouse-notes.md`) |
| 6.7 Arranging one pallet and what it can carry, 6.8 Consolidation | `core.Palletize`; `engine.Pallets` | `PalletizeReferenceTest`: 326 cases (3,680 steps) at tolerance 0.0, among them 98 cases with 205 consolidations and 24 flows with 28 more (`palletize-notes.md`); `PalletizeTest`: 11 of the earlier application's own pallet and consolidation tests. See U2 |
| 6.9 Planning the trailer from pallets, 6.10 Confirming loading | `core.LoadPlan` | `LoadPlanReferenceTest` (reference files `loadplan_constants`, `_helpers`, `_fit`, `_plans`, `_flows`, `_recheck`). Every compared result is the result of a completed search (`loadplan-notes.md`). The notes give no case counts |
| 6.11 Disclaimers and standing texts | `ui.wh.SafetyNote.TEXT`; `io.Exports.DISCLAIMER`, `PALLET_DISCLAIMER`; result statements in `core.Planner`, `core.Palletize`, `core.LoadPlan` | Through the reference tests of the reports and of the plans (the texts are part of the compared documents) |
| 6.12 Limits | Constants of `io.Importer`, `core.Planner`, `io.Storage`, `core.Warehouse` | Reference tests of the constants (`planner_constants`, `warehouse_constants`, `palletize_constants`, `loadplan_constants`); the refusals in the API sessions |

### 7. Build and distribution

The build was not ported; it was made anew for Java. Its parts correspond as follows.

| Checklist | Here | Checked by |
|---|---|---|
| 7.1 Build script | `scripts/build.ps1`: Maven (compile, tests), `jpackage` (program folder with its own Java runtime), required-files check, self-test of each executable, zip, single-file executable, installer, `SHA256SUMS.txt` | The script itself fails at the first step that fails. See T16 |
| 7.2 Executable | `jpackage` application image `WarehouseCube.exe`; single file: `packaging/SingleFile.cs` | Self-test of the folder executable and of the single file (`dist/selftest-folder.json`, `dist/selftest-single-file.json`) |
| 7.3 Installer | `jpackage --type exe` with the WiX Toolset 3: `WarehouseCube-Setup.exe` | The installer is built by the script; it is not installed or self-tested by it: not verified. See T16 |
| 7.4 Self-test of the executable | `app.SelfTest` (`--self-test OUT.json`): the same steps in the same order, with the names adapted (T2) | `SelfTestTest`; run by `scripts/build.ps1` on every executable it builds |
| 7.5 Window test | `app.WindowTest` (`--window-test OUT.json`) | See T5 |
| 7.6 Continuous build | `.github/workflows/build.yml` | See T16 |
| 7.7 Supporting scripts and tests | `parity/*.py` (reference data), JUnit tests | The earlier application's benchmark and pallet-scenario scripts have no counterpart here: U8 |

---

## 2. Known differences

Every difference that the notes of the parts report is listed here, with its source. Nothing is
left out on the grounds that it is small.

### Deliberate differences

There are three: one changed rule (D1) and two functions the earlier application does not have
(D2, D3).

**D1. In Consolidation, *Approve* is enabled for a plan that stacks whole pallets.**
In the earlier application the *Approve* button was disabled whenever a plan moved no box, and a
*Stack Whole Pallets* plan (the default strategy) always moves no box. Such a proposal could
therefore never be approved from the interface, although the backend accepts the approval and
the confirmation dialog for stacks exists (feature checklist, section 8). Here a consolidation
plan can be approved when it passed its checks and has steps to carry out
(`ConsolidationModel.approveDisabled`), so a stacking plan can be approved, ticked off and
confirmed. Source: `ui-guide.md`, "Pallet workflow screens".

**D2. Airbags in the Load Planner (from version 1.2.0).**
The earlier application has nothing of the kind. Where a pallet loading plan leaves empty floor
inside the load at least 10 cm (4 in) wide (between neighbouring freight, at a side wall or the
front wall, or a hole in the middle of the load), the Load Planner fills it with airbags, one
for every 45 cm (18 in) of its width: a tile with their number and the space they take up in
total, a list with one row per bag, their solid boxes in the trailer view with a legend entry
and their own count under the view, and a line for gaps that take more than three bags side by
side. The two widths can be changed for the session. It is an addition only: `core.Airbags` works on the positions of a
stored plan and changes nothing; `app.Api` has one more method, `wh_airbags` (31 instead of 30);
plans, project files, preferences, every other method, the printed pages and the workbooks are
as before, so a project still opens in the earlier application and the recorded sessions still
replay unchanged. Source: `loadplan-notes.md`, "Airbags"; `user-guide.md`, section 7.

**D3. The loader's phone in Loading Mode (from version 1.2.0).**
The earlier application has nothing of the kind, and its desktop program opens no network port.
Here *Phone* in Loading Mode opens the dialog *Loader's phone*, in which the user can switch on a
small web server inside the program (`app.PhoneServer`). While it is on, a phone in the same
local network that has the address (shown as text and as a QR code; it carries a random token)
gets one page: the approved loading plan step by step, the trailer in 3D, from above and from the side, the airbags of
the plan with a mark when each is due, and a large *Loaded* button. The server is off until it is
switched on, and it stops when it is switched off, when another project is opened or made, and
when the program closes. It offers the page, the plan as a document, and three requests:
confirm a pallet as loaded, record that the pallet loaded last was unloaded, and report that a
pallet cannot be loaded. Each of the three is carried out by the same call as the control of
Loading Mode that does the same (`wh_apply` with `confirm_load`, `pallet_unload`,
`pallet_exception`), so the rules and the refusals are those of Loading Mode and nothing new is
stored: a phone's confirmation leaves the project exactly as the button of Loading Mode does.
No other method of the backend can be reached through it. *Save page for offline use* writes the
same page with the plan in it as one file; ticks in that file stay on the phone. It is an
addition only: `app.Api` has one more method, `phone_page` (32 instead of 30, with
`wh_airbags`), which writes that file; plans, project files, preferences, every other method,
the printed pages and the workbooks are as before, and the recorded sessions still replay
unchanged. One library was added for the QR code (`com.google.zxing:core`, Apache License 2.0),
and the packaged runtime includes the module `jdk.httpserver`. Source: `app-notes.md`, "The
loader's phone"; `ui-guide.md`, "Pallet workflow screens"; `user-guide.md`, section 8.

**D4. Measuring with the camera of the loader's phone (from version 1.2.0).**
The earlier application has nothing of the kind. On the page of D3 a loader can measure a
pallet or a box from one photo taken from a corner: the scale is the height at which the phone
is held above the floor, set once on the phone, and the box is fitted as a cuboid standing on
the floor (`app.Cuboid`; the focal length comes from the photo's EXIF data, `app.Exif`). As
the more exact way the loader can photograph two faces with a printed measuring card on them (a 150 mm square frame with a QR code, saved
as a PDF from the dialog *Loader's phone* by the new API method `measure_card`). The desktop
program finds the card and the face in the photo and returns the size of the face
(`app.Measure`, `app.PhotoMeasure`); the loader checks the outline on the photo and confirms.
Text with a weight and its unit is read with the text recognition of Windows (`app.BoxText`)
and only offered, never entered. Nothing new is stored and no stored format changed: a
measurement of a pallet is the existing action `pallet_update` with the patch `measured`, as
the measured fields of Pallets send it, so the plan review that follows is the existing one; a
new box is an ordinary line of the freight list (`description` says how it was measured).
Photos are not kept. The server has two more requests of the first kind (`measure`,
`add_box`) and three addresses that answer about a photo without touching the project
(`measure/photo`, `measure/size`, `measure/box`, and for one photo without the card
`measure/shot`, `measure/fit`); only the two that take a photo accept a large body. `app.Api` has 33 methods. No library was added (the card is read with the
`com.google.zxing:core` of D3). Source: `app-notes.md`, "Measuring from a photo";
`user-guide.md`, section 8.

### Technical differences

These follow from the other technology. The functions are meant to be the same.

**T1. The interface is JavaFX, not a web page in a browser component.**
No browser runtime is needed. The start-up check for one (a message box and exit code 2) does not
exist (`app-notes.md`). There is no browser profile folder, so the environment variable that
moved it in the earlier application has no counterpart; the notes do not mention it.

**T2. Calculations run on a background thread of the program, not in a child process.**
An optimization or pallet job is one daemon thread with a 64 MB stack. Cancelling does not kill
anything: the search stops cooperatively the next time it reads the clock or reports progress.
The answer to *Cancel* is still immediate and has the same content (the best checked plan found
so far). The self-test's step names say "in the background" where the earlier application's say
"in the child process" (`app-notes.md`).

**T3. Printing goes through the system's web browser.**
A page to print is written to a temporary file and opened in the default browser, where the
print dialog comes up. The earlier application printed from inside its own window. The page
itself is the same characters (`ui-guide.md` section 6, `exports-notes.md`).

**T4. Dialogs.**
The file dialogs are those of JavaFX on the application's window (`app-notes.md`). Dialogs of the
program open inside the window over the dimmed content (`ui-guide.md`). The question on closing
with unsaved changes is a JavaFX alert with *Yes* and *No* and the same words; the earlier
application used a system message box.

**T5. The window test checks less.**
`--window-test` does not open and close the system's *Save as* dialog (the earlier check needed
native calls this program does not have). Its result has no `save_dialog` and no `webview2`
entry; `webgl` there means "this computer can draw 3D scenes" (`app-notes.md`).

**T6. Excel workbooks differ inside the file.**
Same sheets, cells, types, looks, column widths and frozen panes; but text is kept in the shared
string table (the earlier application writes it into the cells), and the document properties
(creator, dates) are those of the library used here. A carriage return in text becomes a line
feed, which is what a reader finds in the earlier application's file as well
(`exports-notes.md`).

**T7. The PDF report differs inside the file, and in three details.**
The pages are laid out by this program and written through another PDF library. Reported
differences (`exports-notes.md`):

- the file's internals (object layout, producer, dates; a paragraph's text written in one piece
  instead of several; the ruled lines of a table in another order);
- the trailer picture is read as PNG, JPEG, GIF, BMP or TIFF; other picture formats that the
  earlier application could read (WebP, for one) give "(The trailer picture could not be read.)".
  The program itself only hands in PNG;
- a soft hyphen in a text that also contains one of `& < > " '` is dropped without the line being
  allowed to break there;
- the notes also list, under the same heading, that the titles of the columns are black and
  regular on the blue header row, "as in the original".

**T8. Old `.xls` workbooks and damaged `.xlsx` files** (`importer-notes.md`).

- The reason given for a damaged `.xls` (cut short, encrypted, older than Excel 97) is that of
  the library used here, so the middle of the message "The .xls workbook could not be opened: ….
  Save it as .xlsx and try again." differs; its beginning and end are the same.
- A chart sheet in an `.xls` may be listed as a sheet that is empty.
- Malformed XML inside an `.xlsx` is refused with the same frame ("The workbook could not be
  opened: …") but with another reason inside.

The notes say that none of the `.xls` differences can be closed with the library used.

**T9. Wording of internal-fault details.**
Messages for the user are the same texts. Where the earlier application answered with a fault it
does not word itself ("Something went wrong inside the application: …", "The request could not
be handled: …", "The optimization stopped because of an internal error: …"), the words after the
colon are those of the Java runtime and differ. The reference tests require the same kind of
answer and list the differing words in `<build folder>/app-fault-wordings.txt` (`app-notes.md`).
The kinds of internal fault also differ in name throughout (`core-notes.md` trap 8,
`palletize-notes.md`, `storage-notes.md`, `warehouse-notes.md`); a user sees this only in
`errors.log`.

**T10. Recent projects on a mapped network drive.**
The earlier application stores the path in its `\\server\share` form; this program keeps the
drive letter. For such files the two programs store different texts for the same file. Both open
it; the file may be listed twice after switching programs (`storage-notes.md`, difference 3).

**T11. A stored plan whose lines are not records.**
A project file with `"lines": "abc"` inside a stored plan made the earlier application fail with
an internal error; here the plan is left out with the notice for unreadable plans
(`storage-notes.md`, difference 1).

**T12. Stored plans with a not-a-number or infinite coordinate.**
They do not come out as in the earlier application, which writes `nan` / `inf` into the
instruction text and marks the plan invalid, or leaves the plan out. Here formatting such a
number is a fault, and the engine's checker accepts a not-a-number position that the earlier
one refuses. Four reference cases are skipped for this
(`StorageCasesReferenceTest.WAITING_FOR_THE_PLAN_CHECK`). Related: a plan handed to the plan
check with a not-a-number size makes the earlier engine fail, while this engine returns a plan
full of not-a-number values; with a not-a-number width both return the same plan
(`storage-notes.md` difference 2, `core-notes.md` trap 7). Such files are not written by either
program.

**T13. The JSON reader accepts some text the earlier one refuses.**
`Storage` checks the two cases found by the reference tests itself before reading (control
characters inside a text, numbers with leading zeros) (`storage-notes.md`, difference 4). Other
such cases, if any, are not known: see U6.

**T14. Narrower number ranges, and values refused earlier.**

- In the engine, a line's quantity, priority, maximum stack and delivery stop and a placement's
  unit number are 32-bit whole numbers: values beyond that range stop at its ends, and a maximum
  stack or delivery stop that is not whole loses its fraction. The earlier application has no
  bound; both refuse quantities over 100,000 long before (`core-notes.md` trap 6).
- Quantities read from CSV by the engine's own reader: a whole number beyond the 32-bit range
  becomes the largest such number (`engine-notes.md`).
- A pallet count that does not fit 64 bits is treated as the largest 64-bit number
  (`warehouse-notes.md`).
- A simulation seed that does not fit 64 bits is a fault; the earlier application accepts any
  size. The interface sends small numbers (`warehouse-notes.md`).
- The `patch` of a pallet update must be a document; the earlier application would also take a
  list of pairs, which nothing sends (`warehouse-notes.md`).
- A truck `preset` or a structure `kind` that is not text is passed on as its text
  (`core-notes.md` trap 6).
- A freight line without usable numbers, or a truck without its three sizes, handed directly to
  the conversion for the engine is refused at once; the earlier application builds the object and
  fails later (`core-notes.md` trap 5).
- Saving `prefs.json` or `trucks.json` and saving a project with a not-a-number value fail with
  other internal fault types than before (`storage-notes.md`, "What is thrown").

**T15. Look and drawing.**
The notes of the interface (`ui-guide.md`) describe how the look was rebuilt, not a list of
differences. What follows from them and from the sources:

- *Fonts*: the Geist typeface is carried as separate font files per weight (Regular, Medium,
  SemiBold, Bold, each also with digits of equal width), because JavaFX knows only normal and
  bold; text is rendered by JavaFX, not by a browser.
- *Scrollbars, controls, tooltips, menus*: JavaFX controls styled by the program's style sheet
  (thin scrollbars, 10 pixels wide), not browser elements. Menus, popovers and tooltips float in
  windows of their own.
- *Colours*: the same palette; see-through variants of a colour are separate named colours
  because JavaFX cannot make a looked-up colour transparent.
- *3D view*: drawn with JavaFX 3D. Lines (outlines, frames, grid, measuring lines) are drawn as
  thin bars and rims, not as line primitives; freight is held in meshes of 256 units instead of
  one instanced draw call; SKU labels come from a label picture built by the program. The
  message for a computer without 3D graphics keeps the earlier wording, including the word
  "WebGL".
- *Long lists* draw only the rows on screen, as before.

That the screens look the same as the earlier application's was judged by comparing pictures
with its screenshots; the notes record no result of that comparison: see U3.

**T16. Build, packaging and distribution** (`scripts/build.ps1`, `.github/workflows/build.yml`,
`packaging/`).

- File names: `WarehouseCube.exe`, `WarehouseCube-Setup.exe`, `WarehouseCube-Portable.zip`
  (earlier: `WarehouseCubeApp…`). Inside the program the name `WarehouseCubeApp` is kept where
  the earlier application used it: the data folder, the title of the closing question, the
  start-up failure message, and the footers of the reports.
- The single-file executable unpacks the program once per version into
  `%LOCALAPPDATA%\WarehouseCube\program` and removes the copies of earlier versions; the earlier
  one unpacked itself at every start.
- The installer is made with `jpackage` and WiX instead of Inno Setup. It installs for the
  current user with a choice of folder, and always creates the desktop shortcut, the Start Menu
  entry and the `.warehousecube` association; in the earlier installer the shortcut and the
  association were optional tasks, "all users" could be chosen, and the program could be started
  at the end. Whether the installer closes a running copy on update: not verified.
- The example files are in the folder `app\examples` of the program folder.
- The program runs with a fixed upper limit of 2 GB for the Java heap.
- The build has no step that checks an engine copy against a manifest (the engine is part of
  this source tree), and no step that regenerates the example files.
- The continuous build does not run the window test. The release job requires the tag to equal
  the version in `pom.xml`; it does not require the tag to be on `main` or the release notes
  file to exist (without it GitHub generates the notes), and it does not verify the checksums
  again. The artifact is named `WarehouseCube-windows`.

**T17. Development server.**
`app.DevServer` offers the same addresses on 127.0.0.1 as the earlier development server. It is
not part of the desktop program, which opens no port of its own accord (the one port a user can
switch on is D3; `app-notes.md`).

### Limits and unverified items

**U1. Opening projects with the real pallet estimates and plan re-check ("full").**
Every opening in the storage reference data is recorded twice: `plain` (the two steps that belong
to other parts replaced by fixed stand-ins) and `full` (the unchanged earlier application).
`storage-notes.md` says the tests run `plain`, and that the `full` tests are skipped until
`Palletize.refresh` and `LoadPlan.recheck` exist; `full` differs from `plain` for 4 project files
and 13 cases. Both methods exist now and the tests switch themselves on when they find them, but
no notes file records the `full` tests' result: **not verified here**; see
[verification.md](verification.md).

**U2. Consolidation with the real load planner behind it.**
In `PalletizeReferenceTest` the trailer fits and stacking checks marked `replay` are the earlier
load planner's recorded answers, not computed by `LoadPlan`. `palletize-notes.md` says the same
cases "can be run with the real callbacks" once `LoadPlan` exists; no notes file reports that
this was done. The combination is exercised through the API sessions `pallets` and `manifest`
("consolidation with every strategy", `app-notes.md`). Beyond those sessions: **not verified**.

**U3. The look of the interface.**
The scripted checks (`ShellCheck`, `TruckCheck`, `FreightCheck`, `CenterCheck`, `WhCheck`) and
`Snapshot` write pictures to be compared by eye with the earlier application's screenshots. The
notes record neither a result of these checks nor of the comparison, and no pixel comparison
exists: **not verified** in the notes. The earlier application's browser tests (whole workflow,
pallets, example, desktop, performance) have these scripted checks as their counterpart; a
one-to-one port of them is not reported.

**U4. Two-way file checks.**
`parity/check_io_storage_cross.py` and `parity/check_io_exports_cross.py` let each program read
what the other wrote. They are run by hand, need the earlier application beside the repository,
and are not part of `mvn test`. The notes describe them but record no result: **not verified
here**; see [verification.md](verification.md).

**U5. Tests that are skipped in some circumstances.**
`ImporterTemplateTest` is skipped when the earlier application is not checked out next to the
repository (so also in the continuous build). Four storage cases are skipped (T12).

**U6. Cases outside the reference data.**
Equality is shown for the recorded inputs. Known soft spots that the notes name:

- lower-casing for duplicate detection agrees with the earlier application "for the cases
  tested" (German, Turkish dotted I, Greek final sigma) (`core-notes.md` trap 10);
- the JSON reader may accept further texts the earlier one refuses (T13);
- floor division of floats in the shared arithmetic helper is not always the earlier
  application's (`1.0 // 0.1`); the pallet builder has its own exact version, and the notes ask
  for the same wherever a result is compared (`engine-notes.md`). Whether every such place was
  found: not verified.

**U7. Results that depend on the clock.**
A search that is cut short by its time limit gives a result that depends on the speed of the
computer, in both programs. All reference comparisons use searches that finished by themselves.
For a cut-short search, equality with the earlier application cannot be expected and is **not
verified**. This concerns in particular the short searches behind pallet estimates, proposals
and consolidations (0.3 to 1.0 s each): "on a slow or busy machine a big mixed pallet can come
out differently from run to run, in the original as here" (`palletize-notes.md`). It also
concerns *Maximum Cube*, whose last stage is deterministic only when it ends at its cap of 200
rounds or by loading everything (`core-notes.md` trap 3).

**U8. Speed.**
The earlier application's benchmark and pallet-scenario documents have no counterpart here. The
notes give two figures only: a test with 10,000 units through the API, and about 4 ms per step
for the 3D view with 10,000 units. A comparison of planning times between the two programs:
**not verified**.

**U9. Installer, update, file association, signing.**
The build script self-tests the program folder and the single file, not the installed program.
Installing, the shortcuts, the `.warehousecube` association, updating over an older version and
uninstalling: **not verified** in the notes. The executables are not code-signed.

**U10. Window and system integration.**
The system *Save as* dialog (T5), dropping files on the window, printing through the browser,
and the keyboard shortcuts are not covered by a test the notes name: **not verified** in the
notes beyond the scripted checks.

**U11. Parts without a notes file.**
There is no notes file for `util` (its reference data: `golden/util`, test `FoundationTest`) and
none listing differences for the engine or for the individual screens. `engine-notes.md`,
`core-notes.md`, `warehouse-notes.md`, `palletize-notes.md` and `loadplan-notes.md` have no
section named "known differences"; what they report as deviations stands under "traps" and is
listed above (T12, T14, U6, U7). Case counts for the engine, planner, importer, exports, load
plan and API tests are not given in the notes.

**U12. Limits that are the same in both programs.**
Heuristic search without proof of optimality; freight as rectangular boxes; one pallet type per
project; stacks two high; the pallet plan uses the selected truck only; password-protected
workbooks are not read; English only. A plan can be empty although freight would fit, when the
checker rejects every candidate ("No candidate plan passed the plan checker."), with some
combinations of zone and stacking rules, "in the original as here" (`engine-notes.md`).

---

## 3. Inconsistencies of the earlier application

Section 8 of the feature checklist lists points where the earlier application looks unfinished
or contradicts itself. They are not acceptance items.

| Point | Here |
|---|---|
| A *Stack Whole Pallets* proposal cannot be approved | Changed on purpose: D1 |
| The interface sends and reads panel states, but the backend stores only units, theme and viewer options | The same: `Storage.setPrefs` keeps only `units`, `theme` and `viewer` (`storage-notes.md`) |
| Theme default `light` in the backend, `system` in the interface | The state knows `system`, `light` and `dark` (`ui-guide.md`); the default: not verified in the notes |
| `print_pallets` reads `id`, the contract document says `plan_id` | `Exports.palletsHtml` takes the plan id of the consolidation (`exports-notes.md`); the parameter name at the API: covered by the recorded sessions, not stated in the notes |
| `load_clear` exists in the backend and no control calls it | The action exists (`LoadPlan.ACTIONS`: `load_decide`, `load_clear`, `confirm_load`) |
| Pallet settings without a control; the `fill` parameter of `simulate` | Not stated in the notes |
| The window is titled `WarehouseCubeApp`, the interface says `WarehouseCube` | Both names are kept where they were (T16) |
| The volume goal in the plan statement is always in cubic feet | Not stated in the notes. The statement is part of the compared plan documents |
| Code with no caller | Not stated in the notes |
| The import preview shows at most 11 mapped columns | Not stated in the notes |
| Removing a truck or a freight row asks for no confirmation | Not stated in the notes. The rule of the port is "same behaviour" (`porting-guide.md`) |

Where this table says "not stated in the notes", the rule that applied was the first rule of the
porting guide (port every behaviour, change nothing), but no notes file confirms the single
point: **not verified**.
