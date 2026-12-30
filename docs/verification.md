# Verification

What was run to check WarehouseCube (this repository: Java 21, JavaFX) against the earlier
application, with which data, and what came of it. Everything in this document was run and its
result read on 26 December 2026; what was not run is listed in the last section and nowhere
called tested.

Computer: Windows 11 Pro, Intel Core i7-1195G7 (8 logical processors), 15.7 GB of memory, display
scaled to 150 %. Java: Temurin 21.0.13. All builds went into `target-integration` (the packaging
build's `target` and `dist` were not touched). Every program was started with a data folder of its
own in a temporary folder, so no real settings were read or written.

Contents:

1. [Summary](#1-summary)
2. [Test suite](#2-test-suite)
3. [Scripted checks of the interface](#3-scripted-checks-of-the-interface)
4. [The application itself, section by section](#4-the-application-itself-section-by-section)
5. [Side-by-side comparison with the earlier application](#5-side-by-side-comparison-with-the-earlier-application)
6. [Large data and responsiveness](#6-large-data-and-responsiveness)
7. [Unusable input](#7-unusable-input)
8. [Defects found and corrected](#8-defects-found-and-corrected)
9. [Remaining differences](#9-remaining-differences)
10. [Not verified](#10-not-verified)
11. [How to repeat it](#11-how-to-repeat-it)

## 1. Summary

- Test suite: 2,462 tests, 0 failures, 0 errors, 0 skipped (run twice: before and after the
  correction of section 8).
- Scripted checks of the interface on this program's own backend, light and dark: all pass
  (37 + 99 + 218 + 123 + 203 checks in each theme, and 47 in the check added for section 8).
- Side by side with the earlier application on the same data, through both programs' interfaces
  for callers: 4,056 answers and files compared in 24 datasets. 4,023 identical. 7 depend on a
  search that the clock cut short. 26 differ; of these 23 come from one time-boxed search in the
  consolidation (identical once the clock is held still, section 5.3), 2 were single answers that
  did not repeat, and 1 is the wording of one damaged workbook (section 9). One input outside
  the script, a truck of absurd length, is answered differently (section 9).
- One defect was found and corrected: with thousands of records left behind, the results panel
  froze the window for minutes (section 8).
- The free-space overlay in the Load Planner trailer view was left as it is: it already follows
  the current source of the earlier application (section 4.2).

## 2. Test suite

`mvn -B -DbuildDirectory=target-integration test`

| Run | Tests | Failures | Errors | Skipped | Time |
|---|---|---|---|---|---|
| Before any change | 2,462 | 0 | 0 | 0 | 3 min 33 s |
| After the correction of section 8 | 2,462 | 0 | 0 | 0 | 3 min 23 s |

69 test classes. The scripted checks of section 3 are programs, not part of this number.

## 3. Scripted checks of the interface

Each check was run against `com.warehousecube.app.DevServer` (this program's backend behind the
same interface the checks were written against), started fresh with an empty data folder for every
run, once with the light and once with the dark theme.

| Check | What it drives | Light | Dark |
|---|---|---|---|
| `ui.dev.ShellCheck` | window frame, sections, menus, dialogs | 37 of 37 | 37 of 37 |
| `ui.center.CenterCheck` | the middle of the Truck section, 3D view, instructions | 99 of 99 | 99 of 99 |
| `ui.truck.TruckCheck` | trucks, freight summary, optimization, results | 218 of 218 | 218 of 218 |
| `ui.freight.FreightCheck` | import, freight table, freight status | 142 of 142 | 123 of 123 before the stage "Scan box" was added; not run again |
| `ui.wh.WhCheck` | pallets, consolidation, Load Planner, Loading Mode, Results | 217 of 217 | 203 of 203 before the stage "Scan box" was added; not run again |
| `ui.truck.UnplacedTableCheck` (new, section 8) | long list of freight not loaded | 47 of 47 | – |

`TruckCheck` was run again in both themes after the correction of section 8: 218 of 218 both
times.

One check had to be changed, not the program. `ShellCheck` registered its stand-in screens before
the application started; the application's own screens, installed at start, replaced them, and 5
of its checks failed. The check now registers its stand-ins once the window is ready and counts
the screens built from then on. With that it passes; no fault of the backend or the window was
behind the failures.

## 4. The application itself, section by section

`src/test/java/com/warehousecube/app/AppTour.java` starts the real application the way the
launcher does (`Api`, the window services, `MainApp`), opens a project file and walks through
every section, acting as a user would through the application's own state: Truck (empty, Quick
plan, loading instructions), Freight, Pallets (list, one pallet), Consolidation (settings, a
proposal), Load Planner (settings, new plan, approved plan), Loading Mode (start, all moves
confirmed), Results. At each stop it writes a picture and the words on screen.

| Project file | Theme | Result |
|---|---|---|
| Test case 1 – Home renovation, goal 1600 (stack anything that holds) | light | completed, 14 pictures |
| Test case 1 – Home renovation, goal 1600 (stacking as in the file) | dark | completed, 14 pictures |
| Test case 2 – Flooring, 80 pallets, stacked | light | completed, 14 pictures |
| Test case 2 – Flooring, 80 pallets | dark | completed, 14 pictures |
| Test case 3 – Mixed bathroom load, 1.3 trucks | light | completed, 14 pictures |

No step failed and no error message appeared in any tour.

### 4.1 Pictures looked at

These were looked at by eye and held against the pictures in the earlier application's
`docs/screenshots` (`plan.png`, `instructions.png`, `pallet.png`, `consolidation.png`,
`load-planner.png`, `loading-mode.png`), which show other data:

- Test case 1, light: Truck with Quick plan, loading instructions, Freight, Load Planner with new
  plan, Loading Mode with all moves confirmed.
- Test case 1, dark: Load Planner with the approved plan (volume goal 1,600 ft³ shown as
  "1,476 ft³ · 92%").
- Test case 2, light: Loading Mode confirmed, one pallet, Consolidation, Results.
- Test case 3, light: Load Planner with new plan, Consolidation proposal, Loading Mode at the
  start.

Layout, wording, colours and figures agreed with the earlier application's pictures in structure;
nothing was found that needed a change. The other pictures of the 70 were written but not looked
at one by one (section 10).

One thing seen that is the same in both programs: in Loading Mode a piece of loose freight in an
unverified stack shows a red notice that reads only "UNVERIFIED stack:". The earlier application
builds that sentence from a list of reasons that is empty for loose freight; this program gives
the same text (the plans compared in section 5 are identical, this text included).

### 4.2 Free-space overlay in the Load Planner trailer view

Not changed. In the current source of the earlier application the trailer view draws the
free-space marking only when free space is switched on, a load length is known, there are
placements, and the whole sequence is shown (`TrailerViewer.tsx`:
`showFree = opts.freeSpace && loadLength != null && placements.length > 0 && upTo >= placements.length`).
The pallet views pass the parts of the pallets (decks and their boxes) as placements, so with
pallets in the plan the count of placements is larger than the number of steps and the marking is
not drawn; it appears only when every placed unit is loose freight. This program has the same
condition (`ui/viewer/TrailerViewer.java`) and `ui/wh/PalletTrailer.java` passes the load length
the same way. The earlier application's pictures that show "Free at the doors" in the Load
Planner were taken before its change "Draw pallets as decks with their boxes in the trailer view".
The tour pictures of this program show no marking there, as the current source has it.

## 5. Side-by-side comparison with the earlier application

`parity/compare_backends.py` sends the same calls to both programs' development servers
(`wcapp.devserver` of the earlier application, `com.warehousecube.app.DevServer` of this one) and
compares every answer completely: every number exactly, every text, every list in its order.
Files that the programs write are compared too: project files as documents (and each program
opens the other's file), CSV and printable pages as text, workbooks through
`parity/xlsx_describe.py`, PDF files through `parity/pdf_describe.py`.

Set aside, because they differ from run to run in either program: random identifiers, fingerprints
that cover them, time stamps, running times and the seconds named in sentences about a search.

Every optimization got a time limit far above what it needs (600 s; 1,500 s for Maximum Cube). A
search that the clock cut short on either side is marked "clock": how far such a search gets
depends on the speed of the computer, in either program alone as well.

### 5.1 Data

| Dataset | What it is |
|---|---|
| tc1 | owner's "Test case 1 – Home renovation, simulated pallets.xlsx": 54 lines, 351 units, 62 pallets |
| tc2 | owner's "Test case 2 – Flooring, 80 pallets.xlsx": 1 line, 2,240 units, 80 pallets |
| tc2-stacked | owner's "Test case 2 … stacked – pallets and loading.xlsx" (an export, not a manifest) |
| tc3 | owner's "Test case 3 – Mixed bathroom load, 1.3 trucks.xlsx": 18 lines, 158 units, 10 pallets |
| ex-freight, ex-freight-csv | `examples/example-freight.xlsx` and `.csv`: 28 lines, 774 units |
| ex-pallets, ex-pallets-csv | `examples/example-pallet-manifest.xlsx` and `.csv`: 516 units, 44 pallets |
| ex-template, ex-template-metric | the two Excel templates in `examples/` |
| fx-no-units, fx-pallet-csv | two manifests of the earlier application's browser tests |
| fx-mixed, fx-overflow, fx-cartons, fx-no-weights, fx-realistic, fx-parcels | synthetic freight of the earlier application's tests (86 to 590 units) |
| sc-uniform, sc-partial, sc-mixed, sc-two-dest | synthetic pallet projects of the earlier application's tests |
| projects | the owner's six `.warehousecube` files (the five of section 4 and "Demo_Home_Renovation_Load – simulated pallets") |
| edge | unusable input (section 7) |

### 5.2 Results

The number is how many answers and files were compared and found identical. "clock": a search cut
short by the clock, not counted. "–": the dataset has nothing of that kind.

| Dataset | Import | Checks | Quick | Balanced | Maximum Cube | Plan reports | Project files | Consolidation | Load plans | Loading | Pallet reports |
|---|---|---|---|---|---|---|---|---|---|---|---|
| tc1 | 3 | 4 | 1 | 1 | clock ¹ | 15 | 20 | 11 | 12 | 210 | 21 |
| tc2 | 3 | 4 | 1 | 1 | clock, identical | 15 | 20 | **5 of 11 differ** ² | 12 | 102 | 21 |
| tc2-stacked | 3 | 1 | – | – | – | – | – | – | – | – | – |
| tc3 | 3 | 4 | 1 | 2 | 1 | 28 | 25 | 11 | 12 | 194 | 21 |
| ex-freight | 3 | 4 | 1 | 2 | clock ¹ | 28 | 10 | – | – | – | – |
| ex-freight-csv | 3 | 4 | 1 | 1 | clock ¹ | 15 | 5 | – | – | – | – |
| ex-pallets | 3 | 4 | 1 | 1 | 1 | 15 | 20 | **1 of 11 differs** ² | 12 | 102 | 21 |
| ex-pallets-csv | 3 | 4 | 1 | 1 | 1 | 15 | 20 | **4 of 11 differ** ² | 12 | 102 | 21 |
| ex-template | 3 | 4 | 1 | 1 | 1 | 15 | 20 | 11 | 12 | 47 | 20, **1 differed once** ³ |
| ex-template-metric | 4 | 4 | 1 | 1 | 1 | 15 | 20 | 11 | 12 | 53 | 21 |
| fx-no-units | 4 | 4 | 1 | 1 | 1 | 15 | 5 | – | – | – | – |
| fx-pallet-csv | 3 | 4 | 1 | 1 | 1 | 15 | 20 | 11 | 12 | 33, **1 differed once** ³ | 21 |
| fx-mixed | – | 4 | 1 | 1 | 1 | 15 | 5 | – | – | – | – |
| fx-overflow | – | 4 | 1 | 1 | 1 | 15 | 5 | – | – | – | – |
| fx-cartons | – | 4 | 1 | 1 | clock ¹ | 15 | 5 | – | – | – | – |
| fx-no-weights | – | 4 | 1 | 1 | 1 | 15 | 5 | – | – | – | – |
| fx-realistic | – | 4 | 1 | 1 | 1 | 15 | 5 | – | – | – | – |
| fx-parcels | – | 4 | 1 | 1 | clock, identical | 15 | 5 | – | – | – | – |
| sc-uniform | – | 1 | – | – | – | – | 15 | 12 | 12 | 102 | 21 |
| sc-partial | – | 1 | – | – | – | – | 15 | 11 | 12 | 48 | 21 |
| sc-mixed | – | 1 | – | – | – | – | 15 | 11 | 12 | 36 | 21 |
| sc-two-dest | – | 1 | – | – | – | – | 15 | 11 | 12 | 60 | 21 |
| projects (6 files) | – | 6 | 6 | – | – | 78 | 136, **2 differ** ² | 49, **11 differ** ² | 48, 1 clock ⁴ | 909 | 126 |
| edge | – | 1 | – | – | – | – | – | – | – | – | 327 other answers, **1 differs** ⁵ |

Pallet state after import (one or two comparisons in every dataset with pallets) was identical
everywhere and is left out of the table for width. Totals: 4,056 compared, 26 different, 7 "clock".

What the columns hold:

- **Import**: opening the file, the suggested columns and units, the preview, the import itself.
- **Checks**: the start-up answer, the checks of truck and freight.
- **Quick, Balanced, Maximum Cube**: the whole plan (every placement, the loading sequence, the
  figures, the instructions). Balanced counts 2 where the load was also planned on several trucks.
- **Plan reports**: CSV, HTML pages, workbook and PDF of a plan, and the plan checked again.
- **Project files**: the file each program saves, each opening its own and the other's.
- **Consolidation**: all six strategies (Stack Whole Pallets, Balanced, Minimum Pallets, Maximum
  Pallet Utilization, Minimum Handling, Best Trailer Fit), then approve, tick the transfers,
  confirm, and the state afterwards.
- **Load plans**: Plan by Truck and Plan by Packed Status, the printed plan, approval. The two
  owner's projects with a volume goal of 1,600 ft³ (stack anything that holds; stacking as in the
  file) are in "projects".
- **Loading**: every move of the approved plan confirmed in its order, the answer and the statuses
  after each one; refusals (a pallet that is not ready, loose freight that cannot be confirmed)
  word for word.
- **Pallet reports**: pallet list, labels, loading sequence, transfer list, workbook.

In "projects" each of the six files was opened in both programs (notices on opening: none in
either), the stored pending or approved plan was loaded move by move, both planning modes and all
consolidation strategies were run again from the stored state, a Quick plan was made, and
everything was saved and opened crosswise.

Notes:

1. Maximum Cube on these four loads ran into its own stages' time shares on both sides (the
   earlier application took 473 to 916 s, this program 42 to 473 s). Cube utilization, units
   loaded and weight were the same in both (tc1 0.4849, 294 of 351; ex-freight 0.6115, 668 of
   774; fx-cartons 0.9596, 382 of 590). For fx-cartons the whole answer was read: the only
   differences were the number of strategy runs reached (1,454 against 2,868) and the sentence
   that names it. For the other three only those headline figures were held against each other.
2. See 5.3.
3. In the first run the earlier application answered one call with an error where this program
   answered normally (printing the labels in ex-template; the state after loading in
   fx-pallet-csv). The script did not keep the error's text at that time. Both datasets were run
   again completely (Quick mode): 0 differences. Not seen again; cause not established.
4. The pallet plan of "Test case 1 … (stack anything that holds)" in Plan by Truck has a time box
   of 2.5 s for its search. The earlier application needed 8 s on this computer and stopped
   early (6 of 62 pallets); this program finished in 1.9 s (9 of 62 pallets, 2 of them in a
   stack; the same as the plan stored in the owner's file). Given the longest time the planner
   allows (20 s), both programs made the same plan, identical in every detail.
5. Section 9, point 2.

### 5.3 The consolidation differences are the clock's

All 21 differences under "Consolidation", and the 2 project files that hold such a proposal, are
in one place: the candidate "whole pallets moved", whose search has a fixed deadline of 20 seconds
in both programs. On loads of 44 pallets and more that search does not finish in 20 s in the
earlier application, and how far it gets depends on the speed of the program: on tc2 the earlier
application had reduced 80 pallets to 68–70 when the deadline came, this program to 44–49.
Everything before and after that candidate was identical.

To compare the logic without the clock, `parity/compare_unhurried.py` and
`src/test/java/com/warehousecube/core/ConsolidationUnhurried.java` run all six strategies with the
clock that the consolidation reads held at zero and every arrangement search given a thousand
times its time, on both sides:

| Manifest | Pallets | Six strategies, clock held |
|---|---|---|
| Test case 1 – Home renovation, simulated pallets.xlsx | 62 | identical |
| Test case 2 – Flooring, 80 pallets.xlsx | 80 | identical (80 → 16 pallets; Minimum Handling 80 → 23) |
| example-pallet-manifest.xlsx | 44 | identical |
| example-pallet-manifest.csv | 44 | identical |

So the proposals differ only in how far a time-boxed search gets; a faster or slower computer
shifts the earlier application's own results in the same way.

## 6. Large data and responsiveness

`src/test/java/com/warehousecube/app/AppLoad.java` drives the real application with a manifest of
10,000 lines of one unit each (a CSV file it writes), dropped on the window as a user drops a
file. A timer on the interface thread measures the longest time the window did not answer in each
phase. Figures of the last run, on the otherwise idle computer, after the correction of section 8:

| Step | Measured | Longest pause of the window |
|---|---|---|
| Read the file and show the preview of 10,000 rows | 1.8 s | 155 ms |
| Import the 10,000 rows into the project | 1.0 s | 582 ms |
| Open the freight table with 10,000 lines | 1.1 s | 912 ms |
| Scroll the freight table, another part of the list on every frame (300 frames) | 29 ms a frame on average | 796 ms (once) |
| Edit one cell among 10,000 lines | 30 ms to store, 37 ms until the window is free | 48 ms |
| Quick optimization, from the click to the plan on screen, while the sections were changed 6 times | 6.3 s (search itself 4.8 s) | 367 ms |
| Show the plan in 3D (1,217 of 10,000 units loaded, cube 92.1 %) | 2.1 s | 294 ms |
| Turn the 3D view and step through the loading sequence, a change on every frame (240 frames) | 19.5 ms a frame on average | 220 ms |
| List of 8,783 records not loaded, scrolled from end to end | 8 to 15 rows built at a time | 288 ms |
| Maximum Cube running for 7 s | – | 144 ms |
| Cancel Maximum Cube: from the click to the window being free | 272 ms | 240 ms |
| Search threads alive three seconds after cancelling | 0 | – |

After cancelling, no plan and no error message were left behind.

The same run while three comparison runs kept all processors busy gave: Quick from click to plan
17 s (search 12.7 s), longest pause while Quick ran 0.8 to 1.2 s, opening the freight table 3.1 s.

`FreightCheck` (section 3) measures the freight table with 10,000 lines on its own: open 0.6 to
0.7 s, 16 rows built, scrolling 24 to 29 ms a frame, search 30 ms, sorting twice 0.12 s, adding a
row and showing it 0.31 to 0.34 s.

One run of `AppLoad` was thrown away: the computer went to sleep during it (13:14 to 14:02,
Windows power log).

## 7. Unusable input

### 7.1 Through the real application

`src/test/java/com/warehousecube/app/AppEdge.java` drops files on the window of the real
application and enters impossible trucks, and prints the message the user gets. The same input
was given to the earlier application through its interface for callers. The messages were the
same in all 26 cases:

| Input | Message in both |
|---|---|
| a text file, a picture, a PDF | "…" is not a file this application reads. Freight: .xlsx, .xls or .csv. Project: .warehousecube. |
| a picture named .xlsx; a workbook cut in half; a workbook without its last bytes | This is not an Excel workbook (.xlsx). If it is an old .xls file, check its extension. |
| words named .xls | The .xls workbook could not be opened: Unsupported format, or corrupt file: Expected BOF record; found b'not a wo'. Save it as .xlsx and try again. |
| an empty .xlsx; an empty .csv | The file is empty. |
| a CSV file with a header only; a CSV file without sizes | the import dialog opens and asks for the columns and units (no error) |
| a project file cut in half; not JSON; empty; in another encoding | This is not a WarehouseCube project file, or it is damaged. |
| a project file of another format | This is not a WarehouseCube project file. |
| a project file of version 99 | This project was saved by a newer version of WarehouseCubeApp (file version 99). Update the application to open it. |
| truck of length 0; negative width; all sizes 0 | Interior length / width / height must be greater than 0. |
| door wider and higher than the body | The door cannot be wider / higher than the inside of the truck. |
| clearance above the height; longer than the truck | Top / Rear clearance must be 0 or more and less than the interior height / length. |
| negative payload | Maximum payload must be greater than 0 (leave it empty if it is not known). |
| rear axle before the front support | The rear axle position must be further from the front wall than the front support. |
| a truck one kilometre long | accepted, usable volume 6,898.05 m³ |

The first row is worded by the window itself (the same sentence as in the earlier application's
interface source); the earlier application's backend was not asked for it.

### 7.2 Through both interfaces for callers

The dataset "edge" of the comparison: 13 damaged or wrong workbooks, project files and CSV files,
159 calls with impossible trucks, freight and settings (zero and negative sizes, weights and
quantities, doors larger than the body, clearances beyond the body, a truck of one millimetre, of
one kilometre and of a hundred kilometres each way, missing fields, wrong types), 20 files of the
wrong type, 38 damaged project files, 41 empty manifests, 57 calls with impossible freight; 329
answers in all. 328 identical, word for word. The other one is point 2 of section 9. In 5 of the
answers both programs report a fault that neither words itself ("Something went wrong inside the
application: …" followed by the runtime's own words); that is the documented difference of point 4
in section 9 and is not counted.

The first run of this dataset also held a truck of 1e12 cm; it is point 3 of section 9 and was
taken out of the script because of what it does to the earlier application.

## 8. Defects found and corrected

**The results panel froze the window when thousands of records stayed behind.**
`src/main/java/com/warehousecube/ui/truck/UnplacedTable.java`

With the 10,000-unit manifest a Quick plan loads 1,217 units and leaves 8,783 records in "Freight
not loaded". The table built eight interface elements for every record and measured all of them
at every layout. Measured before the correction: the search took 12 s, the plan appeared 178 s
after the click, and the window did not answer for 161 s (166 s in a second run); stepping
through the loading sequence afterwards paused for up to 4 s.

Now a list of more than 150 records builds only the rows in view (8 to 15 at a time). The widths
of the columns and the heights of the rows are measured from the texts, each different text once,
by one unseen cell a column that is styled exactly as the cells shown, so the table is as long,
scrolls as far and looks the same as before. Lists of up to 150 records are built as they were.

- Measured after the correction: section 6 (plan on screen 6.3 s after the click, longest pause
  367 ms).
- `src/test/java/com/warehousecube/ui/truck/UnplacedTableCheck.java` (new) shows the same 400
  records in both forms at five widths and three scroll positions and compares the height of the
  whole table and the place, size and text of every cell in view: 45 comparisons, all equal; then
  a list of 9,000 records: 91 ms to build and lay out, 5 ms a scroll position.
- `TruckCheck` (which checks the table of an ordinary list row by row) passes in both themes, and
  the test suite passes, after the change.

**A check corrected, not the program:** `src/test/java/com/warehousecube/ui/dev/ShellCheck.java`,
described in section 3.

No other file of the program was changed. `pom.xml` was not changed.

## 9. Remaining differences

1. **Searches cut short by the clock.** Maximum Cube on large loads, the 20-second search of the
   consolidation, and a pallet plan whose time box is shorter than the earlier application needs
   on this computer (sections 5.2 and 5.3). The logic is the same; how far a time-boxed search
   gets is not, and this program is the faster one. In every case that was read, this program's
   result was the one further along (fewer pallets left after consolidation, more strategy
   runs).
2. **A damaged workbook, one of 13 cases.** A workbook with a run of zeros in its middle:
   earlier application "The workbook could not be opened: Bad CRC-32 for file
   'xl/theme/theme1.xml'", this program "The workbook could not be opened: invalid stored block
   lengths". The same sentence, followed by the reason the library that reads the archive gives.
   `docs/importer-notes.md` describes this kind of difference for malformed content inside an
   `.xlsx` ("the same frame … but with the Java parser's reason"); this case is of the same kind.
   The 12 other damaged workbooks gave the same message in both.
3. **A truck 10,000,000 km long (1e12 cm), an input no user can reach by accident.** The earlier
   application's search allocated memory without end (stopped by hand at 21.6 GB; its server then
   answered "The optimization process stopped unexpectedly."). This program refuses at once with
   "The optimization stopped because of an internal error: -2147483647"
   (`engine/PackPass.java`, the number of slabs along the truck does not fit a whole number).
   Neither answer is a useful message; this program's does no harm. Not changed, and the case is
   no longer in the script. A truck one kilometre long and one of a hundred kilometres each way
   (1e7 cm) are answered identically by both.
4. **Faults that neither program words itself.** After "Something went wrong inside the
   application:" and "The request could not be handled:" come the runtime's own words, which
   differ between the two (5 answers in "edge", all for requests of the wrong shape that the
   window never sends). Documented in `docs/app-notes.md`.

## 10. Not verified

- **The packaged application beyond what follows.** The build script (`scripts\build.ps1`) ran
  the whole test suite (2,462 tests, none failed or skipped) and built the three release files.
  The program folder and the single-file `WarehouseCube.exe` each passed the self-test with
  their own Java runtime, and the single-file executable opened its window and completed an
  optimization (`--window-test`). `WarehouseCube-Setup.exe` was installed silently for the
  current user: it created the program folder, the desktop shortcut, the Start Menu entry and
  the `.warehousecube` association, and the installed program passed the self-test and the
  window test. Not done: the installer's own pages, opening a `.warehousecube` file by
  double-click, updating from a lower version (installing the same version again is refused by
  Windows Installer with code 1638), uninstalling, and a computer without any Java installed.
  Sections 1 to 9 ran from the compiled classes.
- **The system's file dialogs** (Open, Save As, choosing a folder) and **printing** to a printer
  or from a browser. Files were given to the application by dropping them and by its own state;
  printable pages were compared as text, not printed.
- **Pictures, pixel by pixel.** The pictures of section 4 were held against the earlier
  application's documented pictures by eye; those show other data. The two programs were not
  pictured side by side on the same project. Of the 70 tour pictures, 14 were looked at.
- **Mouse and keyboard handling in the 3D view** (dragging to turn, wheel to zoom, right-drag to
  move) and **manual adjustment** of a plan in the real application: the views and steps were
  changed through the application's state. The scripted checks of section 3 cover them on their
  own terms.
- **Maximum Cube in full detail on tc1, ex-freight and ex-freight-csv**: cut short by the clock on
  both sides, headline figures equal, the placements not compared (note 1 of 5.2).
- **Balanced and Maximum Cube on the six project files**: only Quick was run from them (the
  manifests of the same test cases went through all three modes).
- **The two single differing answers of note 3 in 5.2**: not reproduced, cause not established.
- **Consolidation with the clock held still on the project files themselves**: done for the
  manifests of test cases 1 and 2 and the example pallet manifest, which hold the same pallets.
- **Loads larger than 10,000 units, long sessions, memory use over time.**
- **Other computers, other display scalings than 150 %, other versions of Windows.**
- **Old `.xls` workbooks that are valid**: only an invalid one was given to the real application.

## 11. How to repeat it

Build and test (never into `target` while a packaging build runs):

    mvn -B -DbuildDirectory=target-integration test
    mvn -q -B -DbuildDirectory=target-integration -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=target-integration/cp.txt

Class path for the programs below: `target-integration/classes;target-integration/test-classes;`
followed by the contents of `target-integration/cp.txt`. Set `WAREHOUSECUBE_DATA_DIR` to an empty
temporary folder for every program.

| What | Program |
|---|---|
| Backend for the scripted checks and the comparison | `com.warehousecube.app.DevServer --port N --out DIR` |
| Scripted checks | `com.warehousecube.ui.dev.ShellCheck`, `ui.center.CenterCheck`, `ui.truck.TruckCheck`, `ui.freight.FreightCheck`, `ui.wh.WhCheck`, `ui.truck.UnplacedTableCheck` |
| Tour of every section | `com.warehousecube.app.AppTour --out DIR --name N --theme light file.warehousecube` |
| 10,000 units | `com.warehousecube.app.AppLoad --out DIR` |
| Unusable input | `com.warehousecube.app.AppEdge --out DIR --project file.warehousecube --workbook file.xlsx` |
| Side by side | `parity/compare_backends.py` (its header says how to start it) |
| Consolidation with the clock held | `parity/compare_unhurried.py record …`, `com.warehousecube.core.ConsolidationUnhurried`, `parity/compare_unhurried.py compare …` |

Do not build while a server or a check is running from `target-integration`: they load their
classes from there as they need them.
