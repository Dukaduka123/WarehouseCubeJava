# WarehouseCube

A standalone Windows program for planning how freight is loaded into a truck or trailer:
trailer cube optimization, pallet building and consolidation, load planning by pallet and
step-by-step loading.

**Add a truck. Import an Excel file. Optimize. View the loading plan.**

It runs on one computer with no account, no server and no internet connection. Freight data
never leaves the computer.

This repository is a complete rewrite, in Java 21 with JavaFX, of the original WarehouseCube
application (called "the earlier application" below). It is meant to do the same things with the
same results and to read and write the same files, so that the two can be compared feature by
feature: see [docs/comparison.md](docs/comparison.md).

> **Planning aid.** WarehouseCube does not replace approved cargo securement procedures,
> equipment operating requirements or warehouse safety policies. A plan that fits is not thereby
> safe. See the [safety notice](#safety-notice).

## Contents

- [What it does](#what-it-does)
- [Download](#download)
- [System requirements](#system-requirements)
- [Quick start](#quick-start)
- [Where data is kept](#where-data-is-kept)
- [Features](#features)
- [Known limitations](#known-limitations)
- [Building from source](#building-from-source)
- [Running the tests](#running-the-tests)
- [Project layout](#project-layout)
- [How the results were verified](#how-the-results-were-verified)
- [Safety notice](#safety-notice)

Further documentation:

| Document | Content |
|---|---|
| [docs/installation.md](docs/installation.md) | Installing, updating, uninstalling, troubleshooting |
| [docs/user-guide.md](docs/user-guide.md) | Every section of the program, step by step |
| [docs/comparison.md](docs/comparison.md) | Feature-by-feature comparison with the earlier application, and every known difference |
| [docs/verification.md](docs/verification.md) | What was tested, how, and with what result |
| [docs/release-notes/v1.1.1.md](docs/release-notes/v1.1.1.md) | Release notes of this version |
| [docs/feature-checklist.md](docs/feature-checklist.md) | The acceptance list: what the earlier application does, item by item |

## What it does

The window has seven sections, in the order the work happens:

| Section | What it is for |
|---|---|
| **Truck** | Trucks, the freight list, and box-by-box plans: optimize, look at the plan in 3D, read the results, adjust by hand, step through the loading instructions, export. |
| **Freight** | Packing status. How many boxes of each line and order are *Packed* or *In Packing*, edited one at a time or in bulk, with running totals. |
| **Pallets** | One record per pallet label: contents, sizes, weights, packing and loading status, a 3D view, *Optimize Pallet*, printable labels. |
| **Consolidation** | Combine partly filled pallets into fewer: by stacking whole pallets, or as a list of box transfers. A proposal to approve and then carry out. |
| **Load Planner** | Plan the trailer from pallets, single or double stacked; approve, replan, keep versions. |
| **Loading Mode** | The approved plan one pallet at a time, confirmed by label. |
| **Results** | Totals and utilization: actual, loadable now and forecast. |

## Download

Releases: <https://github.com/Dukaduka123/WarehouseCubeJava/releases>

| File | Use it when |
|---|---|
| `WarehouseCube-Setup.exe` | You want it installed: desktop shortcut, Start Menu entry, and `.warehousecube` project files that open with a double click. Installs for the current user. |
| `WarehouseCube.exe` | You want a single file. Nothing is installed and nothing else is needed: the file carries the program and its Java runtime. |
| `WarehouseCube-Portable.zip` | You want a folder you can put anywhere: unzip it and start `WarehouseCube.exe` inside. |

A release also carries `WarehouseCube-Excel-Template.xlsx` (an empty freight list to fill in) and
`SHA256SUMS.txt` (the checksums of the files).

**The files are not digitally signed**, so Windows SmartScreen may warn the first time
("Windows protected your PC"). That means the publisher is unknown to Windows, not that something
was detected. Compare the file with `SHA256SUMS.txt` from the release
(`Get-FileHash .\WarehouseCube-Setup.exe -Algorithm SHA256`), then choose *More info* →
*Run anyway*. Do not switch off SmartScreen or antivirus protection.

Details: [docs/installation.md](docs/installation.md).

## System requirements

- Windows 10 or Windows 11, 64-bit.
- No separate Java is needed: every download carries its own Java runtime. No browser runtime
  is needed either.
- A graphics adapter that JavaFX can use for 3D drawing. Without one the 3D view says so, and the
  results, the loading instructions and the exports still work.

## Quick start

1. **Truck**: click *Add truck* and pick a preset (53 ft dry van, 48 ft dry van, 28 ft pup,
   26 ft box truck, 53 ft reefer, containers and others) or *Custom truck: enter my own
   dimensions*. Presets are typical dimensions: measure your equipment, correct the numbers and
   switch on *Verified dimensions*.
2. **Freight**: click *Import Excel* (or drop a file on the window). Check the preview, choose
   the units if the file does not name them, and import. No file yet? *Download template* gives
   you one to fill in, and the installed program carries `example-freight.xlsx` in its
   `app\examples` folder. This repository has more in [`examples/`](examples/).
3. **Optimize**: pick *Quick*, *Balanced* or *Maximum Cube* and click *Optimize Load*.
4. Look at the plan in 3D, read the utilization and the validation result on the right, step
   through the *Loading instructions*, and export or save.

For pallets, consolidation and loading by pallet, go on with the sections *Freight* to *Results*:
see the [user guide](docs/user-guide.md).

## Where data is kept

| What | Where |
|---|---|
| Projects | `*.warehousecube` files, wherever you save them |
| Preferences (units, theme, 3D view options) and the list of recent projects | `%APPDATA%\WarehouseCubeApp\prefs.json` |
| Saved trucks | `%APPDATA%\WarehouseCubeApp\trucks.json` |
| Fault log | `%APPDATA%\WarehouseCubeApp\errors.log` |

The data folder keeps the name `WarehouseCubeApp` on purpose: it is the folder of the earlier
application. Both programs read and write the same preference files, the same saved trucks and
the same project file format (version 2; version 1 files are opened and become version 2), so
they can be used interchangeably on one computer and a project saved by one opens in the other.
One known exception concerns the recent-projects list for files on a mapped network drive; see
[docs/comparison.md](docs/comparison.md#technical-differences).

Setting the environment variable `WAREHOUSECUBE_DATA_DIR` moves the data folder.

Nothing is sent anywhere. The program opens no network port, with one exception that the user
switches on: *Loader's phone* in Loading Mode serves the approved loading plan to phones in the
local network while it is on (see the [user guide](docs/user-guide.md#the-loaders-phone)).

## Features

**Trucks.** Name, interior length, width and height, maximum payload, door opening, space kept
free under the roof and at the doors, optional front-support and rear-axle positions with limits
(for a load-share estimate), a floor load limit, and built-in structures: wheel wells, a
refrigeration unit, beams, shelves, raised floors, areas to keep clear. Freight never occupies a
structure. Eleven presets; trucks can be added, duplicated, renamed, edited, removed, reordered
and saved for future projects. A truck made from a preset says *Typical preset dimensions —
verify against your equipment* until it is marked verified, and plans and reports carry that
notice.

**Freight import.** `.xlsx`, `.xlsm`, `.xls`, `.csv`, `.tsv` and `.txt` files; the import button
and drag and drop offer `.xlsx`, `.xls` and `.csv`. Column names are matched automatically and
can be matched by hand. Only length, width and height are required. **Units are never guessed**:
they are read from headers that name them or you choose them. **Nothing is filled in**: a row
without a dimension is an error you can correct in the preview or leave out; a missing weight
stays *unknown*, that freight is planned by size only and the plan is labelled *geometry-only*.
A manifest with packed quantities and pallet labels creates the pallets too.

**Optimization.** Three search modes (*Quick*, about 2 s; *Balanced*, about 10 s; *Maximum Cube*,
about 60 s; the times are targets), nine objectives (*Maximum cube (volume)* by default), and
rules for support, loading access,
reach, heavy-on-light, orders kept together, delivery-stop order and stacking by category. One
truck, or several trucks filled one after another, with optional automatic allocation of more
trucks of one type. The search runs in the background; *Cancel* stops it and keeps the best
checked plan found so far. The result is described as what it is: the best valid plan found
within the search limits, a heuristic result, not a proven optimum.

**Validation.** Every plan is rebuilt from its final coordinates and checked twice before it is
shown as valid: by the engine's checker, which replays the loading steps, and by a second
checker that shares no code with the engine. A plan that fails is shown as **INVALID** with the
failed check. Opening a project checks its stored plans again.

**Results, instructions, manual adjustment.** Cube and weight utilization, loaded and remaining
volume, units loaded and not loaded with the reason for each line, weight distribution (only when
weights are known), the validation checks and warnings. The 3D view shows the checked
coordinates, with views, layers, colouring by SKU, category, destination, weight, loading
sequence or freight type, and a details card for the selected unit. *Loading instructions* walks
through the sequence one unit at a time. *Adjust manually* moves, turns, removes and locks units,
with undo and redo, and re-optimizes the rest; every change is checked.

**Exports.** PDF report, Excel report, CSV freight assignment (one row per unit), PNG picture,
printed loading instructions, and the project itself. For pallets: an Excel workbook, printable
pallet labels with a barcode, transfer lists and pallet loading steps. Printed pages open in the
system's web browser with its print dialog.

**Packing and pallets.** Packing status per order line and per order. One record per pallet
label, with what is recorded told apart from what is estimated: a pallet's size is *measured*,
from a *confirmed arrangement*, or an *estimate*, and is labelled so wherever it appears.
*Optimize Pallet* proposes an arrangement of one pallet's boxes; it is recorded only when a
person confirms the pallet was rebuilt that way.

**Consolidation.** Six strategies: *Stack Whole Pallets* (the default: complete pallets are set
on top of each other and banded together, and no box is moved by hand), *Balanced*, *Minimum
Pallets*, *Maximum Pallet Utilization*, *Minimum Handling* and *Best Trailer Fit*. Approving
changes nothing; the records change when every transfer or stack has been ticked off and
confirmed.

**Load Planner.** *Plan by Truck* or *Plan by Packed Status*, optionally reserving space for
freight still to come; *Single Stack Only*, *Double Stack Allowed* or *Automatic Stack
Selection*; stacks checked for load-bearing capacity, height, footprint, level top, weight order
and destination, with unverified stacks marked UNVERIFIED everywhere; a volume goal per truck for
comparison; approval, review, replanning around loaded pallets, and version history.

**Loading Mode.** The approved plan one move at a time. A pallet is marked as loaded only when
the loader confirms it by scanning or typing its label or with the button for the pallet shown.
A pallet that was put somewhere else can be recorded where it stands.

**Projects.** New, open, save, save as, recent projects, a question before unsaved changes are
discarded, display units (inches, feet, centimetres, metres, millimetres; pounds, kilograms) that
never change the stored data, light and dark theme.

**Scan Box.** *Scan box* in the Freight table and on a pallet takes length, width and height
from the Android app WarehouseCube Scan, which measures a box with the phone's camera (ARCore
motion tracking and depth; nothing typed, nothing laid beside the box) and sends the confirmed
size over the local network. See [docs/scan-app.md](docs/scan-app.md) for phones, installation,
limits and the state of testing.

## Known limitations

- Heuristic search: good plans, no proof of optimality.
- Freight is planned as rectangular boxes; irregular freight by its outer box.
- Planning aid only: no securement, road-safety or legal axle-weight certification. Axle loads
  are estimates from the positions you enter.
- Time limits are targets. A search that is cut short by its time limit can give a different
  result on a faster or slower computer.
- Manual adjustment is by coordinates and buttons, not by dragging in the 3D view.
- Pallet sizes nobody measured are estimates; stacking rests on the load-bearing capacity you
  enter. One standard pallet type per project (single pallets can be given measured sizes);
  stacks are two high. The pallet plan uses the selected truck only.
- Loose freight is planned in the orientation the manifest gives (it may be turned on the
  floor), and its positions are forecasts: it has no label to confirm in Loading Mode.
- Password-protected workbooks are not read.
- Scan Box (measuring a box with the camera of an Android phone, [docs/scan-app.md](docs/scan-app.md)) is
  covered by automated tests on drawn scenes only. It has not been run on a phone, and there is
  no iPhone app.
- English interface only. The executables are not code-signed.
- Differences from the earlier application, and what has not been verified, are listed in
  [docs/comparison.md](docs/comparison.md).

## Building from source

Needed:

- a JDK 21 or newer (a full JDK: the build uses `jpackage`), named by `JAVA_HOME`;
- Apache Maven 3.9 or newer on `PATH`;
- for the installer only, the WiX Toolset 3.x (`candle.exe`, `light.exe`) on `PATH`;
- Windows, with the .NET Framework 4 compiler that is part of Windows (it compiles the
  single-file executable).

### Compile and run

```powershell
mvn -B -DskipTests package
java -cp "target/classes;target/app/lib/*" com.warehousecube.app.Launcher
java -cp "target/classes;target/app/lib/*" com.warehousecube.app.Launcher C:\path\to\load.warehousecube
```

### Build the release files

```powershell
powershell -ExecutionPolicy Bypass -File scripts\build.ps1
```

`scripts\build.ps1` does this, and stops at the first step that fails:

1. finds the JDK (it must be 21 or newer and have `jpackage.exe`) and Maven, and reads the
   version from `pom.xml`;
2. deletes `dist\` and runs `mvn clean package`, which compiles the program and runs the
   automated tests;
3. packages the program folder with its own Java runtime (`jpackage`, into
   `dist\image\WarehouseCube`), with the template and `example-freight.xlsx` in `app\examples`;
4. checks that the required files are in the folder;
5. runs the folder's `WarehouseCube.exe --self-test` and prints every step (import, optimize,
   save, reopen, the exports, pallets, consolidation, pallet loading plan);
6. zips the folder as `WarehouseCube-Portable.zip`;
7. compiles the single-file `WarehouseCube.exe` (`packaging\SingleFile.cs` with the folder
   embedded as an archive) and runs its self-test as well;
8. builds `WarehouseCube-Setup.exe` with `jpackage` and WiX: desktop shortcut, Start Menu entry,
   per-user installation with a choice of folder, and the `.warehousecube` file association from
   `packaging\file-association.properties`. Without WiX on `PATH` this step is skipped with a
   warning;
9. writes `SHA256SUMS.txt`.

The release files are in `dist\release`; the self-test results are kept as
`dist\selftest-folder.json` and `dist\selftest-single-file.json`.

| Switch | Meaning |
|---|---|
| `-SkipTests` | Package without running the automated tests (the self-tests of the executables still run) |
| `-JavaHome <path>` | The JDK to use, instead of `JAVA_HOME` |
| `-Maven <path\to\mvn.cmd>` | The Maven to use, instead of the one on `PATH` |
| `-Wix <path\to\wix\bin>` | The folder of the WiX Toolset, put in front of `PATH` |

Executables are distributed through GitHub Releases, not committed.

### Continuous build and releases

`.github/workflows/build.yml` runs on every push to `main`, on every pull request, on version
tags and on a manual start, on a Windows runner with Temurin JDK 21. It puts the WiX Toolset 3 on
`PATH` (installing version 3.14.1 when the runner has none), runs `scripts/build.ps1`, requires
`WarehouseCube.exe`, `WarehouseCube-Setup.exe`, `WarehouseCube-Portable.zip` and `SHA256SUMS.txt`
to exist, and uploads `dist/release/` and the self-test results as the build artifact
`WarehouseCube-windows`. When the build fails, the test reports are uploaded too.

A tag of the form `vX.Y.Z` also publishes a release: the tag must equal `v` plus the version in
`pom.xml`, otherwise the release job fails. The release is titled `WarehouseCube vX.Y.Z`, carries
the files of `dist/release/`, and takes its text from `docs/release-notes/vX.Y.Z.md` when that
file exists (otherwise GitHub generates the notes).

```powershell
git tag v1.1.1
git push origin v1.1.1
```

## Running the tests

```powershell
mvn -B test                                  # everything
mvn -B -Dtest='PlannerReferenceTest' test    # one class
mvn -B -DbuildDirectory=target-mine test     # into another build folder, beside a running build
```

The tests are JUnit 5. Most of them are *reference tests*: they feed recorded inputs to the Java
code and compare the whole result with what the earlier application produced for the same input.
One test (`ImporterTemplateTest`) asks the earlier application to read the template workbooks
this program writes and is skipped when that application is not checked out next to this
repository.

The end-to-end self-test of the program itself:

```powershell
java -cp "target/classes;target/app/lib/*" com.warehousecube.app.Launcher --self-test out.json
```

## Project layout

```
pom.xml                    Maven build: Java 21, JavaFX 21, Apache POI, OpenPDF, ZXing (QR codes), JUnit 5
scripts/build.ps1          tests, packages and self-tests the release files
packaging/                 single-file launcher (SingleFile.cs), file association, icon
.github/workflows/         continuous build and release
examples/                  template workbooks and invented example freight lists
docs/                      documentation, notes on each part, the feature checklist
mobile/android/            WarehouseCube Scan, the Android app that measures a box (its own Gradle build)
parity/                    scripts that record the earlier application's results
src/main/java/com/warehousecube/
src/main/resources/        fonts, icons, style sheets, tables
src/test/java/             tests, in the same packages
src/test/resources/golden/ recorded reference results, by part
```

Packages, in the order they depend on each other (`util` ← `engine` ← `core` ← `io` ← `app` ←
`ui`):

| Package | Responsibility |
|---|---|
| `util` | Shared arithmetic, number and text formatting, the random number sequence and JSON reading and writing, all producing exactly the earlier application's figures and texts (`Py`, `PyRandom`, `Json`). |
| `engine` | The packing engine: models, the packer and its strategies, the optimizer, the independent plan checker (`Verify`), weight, stability and unloading analysis, loading instruction texts, pallet building, CSV reading and a command line (`Cli`). |
| `core` | The application's rules on top of the engine: `Planner` (trucks, freight lines, settings, plans), `Checks` (the second, independent plan checker), `Presets`, `Values`, `Warehouse` (packing status, pallet records, every change to a project), `Palletize` (pallet arrangements, estimates, consolidation), `LoadPlan` (trailer plans made of pallets, stacking checks, loading confirmations, result figures). |
| `io` | Files: `Importer` (freight lists and manifests, templates), `Exports` (CSV, Excel, PDF, pages to print, pallet labels), `Storage` (preferences, recent projects, saved trucks, project files). |
| `app` | What makes one program of it: `Api` (the one door the interface calls), `Jobs` (background optimization with progress and cancellation), `Launcher` (entry point), `SelfTest`, `WindowTest`, `DevServer` (development only). |
| `ui` | The JavaFX interface: `MainApp` (the window), `shell` (top bar, sections), `kit` (controls, theme, icons), `state` (the store and the calls to the backend), `lib` (units, formats, colours), `truck`, `freight`, `center` (the Truck section), `viewer` (the 3D view), `wh` (Pallets, Consolidation, Load Planner, Loading Mode, Results). |

The interface never reaches around `app.Api`. Notes on each part are in `docs/*-notes.md`,
`docs/ui-guide.md` and `docs/porting-guide.md`.

## How the results were verified

The earlier application is the specification. For each part, a script in [`parity/`](parity/)
drives the earlier application with fixed inputs and writes the inputs and its results to
`src/test/resources/golden/<part>/`. The reference tests feed the same inputs to the Java code
and compare the whole result: deep, order-sensitive, telling whole numbers from floats. Only
values that legitimately differ from run to run are left out of the comparison (random
identifiers, time stamps, run times). Searches with a time limit are compared only where the
search finished by itself, on both sides.

| Part | Script | Reference data |
|---|---|---|
| `util` | `parity/make_util_golden.py` | `golden/util` |
| `engine` | `parity/make_engine_core_golden.py`, `parity/make_engine_rest_golden.py` | `golden/engine` |
| `core` | `parity/make_core_planner_golden.py`, `make_core_warehouse_golden.py`, `make_core_palletize_golden.py`, `make_core_loadplan_golden.py` | `golden/core` |
| `io` | `parity/make_io_importer_golden.py`, `make_io_storage_golden.py`, `make_io_exports_golden.py` | `golden/io` |
| `app` | `parity/make_app_api_golden.py` (whole scripted sessions through the API) | `golden/app` |

Two further scripts, `parity/check_io_storage_cross.py` and `parity/check_io_exports_cross.py`,
check files in both directions: each program reads what the other wrote.

What was run, with which results, and what remains unverified is in
[docs/verification.md](docs/verification.md). The differences found are in
[docs/comparison.md](docs/comparison.md).

## Safety notice

WarehouseCube is a planning aid.

- It does not replace approved cargo securement procedures, equipment operating requirements or
  warehouse safety policies. A plan that fits is not thereby safe.
- Its reports are not a certification of cargo securement, road safety or legal axle weights.
  Axle loads are estimates from the positions you enter.
- The validation it performs is planning validation: it checks a plan against the dimensions,
  weights and rules that were entered. It cannot check what was not entered or was entered
  wrongly. Preset truck dimensions are typical values, not measurements of your equipment.
- Every result is the best valid plan found within the search limits: a heuristic result, not a
  proven optimum.
- Figures marked *estimate*, *proposed* or *forecast* are not measurements. Stacks marked
  UNVERIFIED are not a validated arrangement.
- The program does not plan blocking, bars or straps. Check the securement of the load before
  the doors are closed.
- Nothing is recorded as packed, rebuilt, transferred, stacked or loaded until a person confirms
  that the physical work was done.

The person responsible for the load decides whether a plan is used.
