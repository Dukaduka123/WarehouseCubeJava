# WarehouseCube user guide

How to use every part of the program. Words in *italics* are the texts of buttons, fields and
messages as they appear on screen.

> **Planning aid.** It does not replace approved cargo securement procedures, equipment operating
> requirements or warehouse safety policies. A plan that fits is not thereby safe.

Contents:

1. [The window](#1-the-window)
2. [Projects, recent files, units, themes](#2-projects-recent-files-units-themes)
3. [Truck section](#3-truck-section)
   - [3.1 Trucks](#31-trucks)
   - [3.2 Freight: importing](#32-freight-importing)
   - [3.3 Freight: the table](#33-freight-the-table)
   - [3.4 Optimizing](#34-optimizing)
   - [3.5 Several trucks](#35-several-trucks)
   - [3.6 The 3D view](#36-the-3d-view)
   - [3.7 Results](#37-results)
   - [3.8 Loading instructions](#38-loading-instructions)
   - [3.9 Adjusting a plan by hand](#39-adjusting-a-plan-by-hand)
   - [3.10 Exports and printing](#310-exports-and-printing)
4. [Freight section: packing status](#4-freight-section-packing-status)
5. [Pallets section](#5-pallets-section)
6. [Consolidation section](#6-consolidation-section)
7. [Load Planner section](#7-load-planner-section)
8. [Loading Mode section](#8-loading-mode-section)
9. [Results section](#9-results-section)
10. [Keyboard shortcuts](#10-keyboard-shortcuts)
11. [Limits](#11-limits)

---

## 1. The window

From top to bottom:

- **The top bar**: the project name, the saved / unsaved indicator, *New*, *Open*, the
  recent-projects menu, *Save*, *Save As*, the units button and the theme button.
- **The row of sections**: *Truck*, *Freight*, *Pallets*, *Consolidation*, *Load Planner*,
  *Loading Mode*, *Results*. The current one is underlined. Badges show the number of pallets,
  the number of open consolidation plans, and *new plan* or *review* on the Load Planner.
- **The page** of the current section.

There is no menu bar: every command is a button, a popover or a drop-down menu. Pointing at a
button shows what it does. Messages appear at the bottom of the window for a few seconds. A
question that needs an answer appears as a dialog with *Cancel* and a button that names the
action.

The program starts in the Truck section with an empty project named *Untitled load*.

Two kinds of work exist side by side:

- **Box by box** (Truck section): the freight list is planned unit by unit into one or more
  trucks.
- **By pallet** (Freight to Results): the freight is followed from packing onto pallets, the
  pallets are consolidated, the trailer is planned from the pallets and loaded pallet by pallet.

Both work on the same project and the same freight list.

## 2. Projects, recent files, units, themes

### Project name

Click the name in the top bar (*Project name (click to rename)*), type, and press Enter or click
elsewhere. Escape restores the old name. An empty name becomes *Untitled load*.

### New, open, save

| Button | What it does |
|---|---|
| *New* | Starts a new, empty project. The display units stay as they are. |
| *Open* (Ctrl+O) | Opens a `.warehousecube` project file. |
| The arrow beside *Open* | *Recent projects*: the last ten saved projects with name, path and date. A file that is no longer there is shown as *File not found* and cannot be chosen; the small x removes an entry from the list. |
| *Save* (Ctrl+S) | Saves to the project's file, or asks for a name the first time. Drawn as the main button while there are unsaved changes. |
| *Save As* (Ctrl+Shift+S) | Saves under another name. |

The indicator beside the name reads *● Unsaved changes* or *Saved*; pointing at it shows the file
path, or *Not saved to a file yet*. The window title starts with ● while there are unsaved
changes.

- *New* and *Open* ask *Discard unsaved changes?* when the project has changes (*Discard
  changes*).
- Closing the window with unsaved changes asks *This load has changes that are not saved. Close
  without saving?* Only *Yes* closes.
- *New* and *Open* are refused while an optimization runs: *Cancel the running optimization
  first.*
- Saving, exporting or printing while a plan is invalid asks first (*This plan is INVALID*); the
  plan stays marked as invalid in the file.
- A project file can also be dropped on the window, or handed to the program at start (see
  [installation](installation.md#opening-warehousecube-files)).

When a project is opened, its stored plans are checked again; anything the program has to tell
you about the file appears as a message.

### Units

The units button in the top bar shows the current units (for example *in · lb*). Its popover
says: *How sizes and weights are shown and typed. Switching never changes the data.*

- *Imperial in · lb* and *Metric cm · kg* switch both at once.
- *Length*: Inches (in), Feet (ft), Centimeters (cm), Meters (m), Millimeters (mm).
- *Weight*: Pounds (lb), Kilograms (kg).

Units belong to the project and are remembered for new projects. Volumes are shown in cubic feet
with inches or feet, otherwise in cubic metres. Number fields accept a decimal point or a decimal
comma and thousands separators (`1,5`, `1.5`, `1.234,5`, `1,234.5`).

### Theme

The sun / moon button at the right of the top bar switches between the light and the dark theme.
Its tooltip also shows the program's version. The choice is remembered.

### Dropping files on the window

Drag a file over the window (*Drop the file to import it*) and let go: a `.warehousecube` file
is opened as a project; an `.xlsx`, `.xls` or `.csv` file opens the import dialog. Any other
file is refused with *"<name>" is not a file this application reads.*

---

## 3. Truck section

The page has three parts: the left panel with three numbered steps (*Truck*, *Freight*,
*Optimize*) and the optimize button at its foot; the 3D view in the middle; the results panel on
the right. The narrow rails between them hide and show the side panels (*Hide the truck and
freight panel*, *Hide the results panel*). A step's number turns into a green check mark when the
step is done.

### 3.1 Trucks

**Adding a truck**

1. Click *Add truck* in step 1.
2. In the dialog *Add a truck*, pick a card:
   - under *Standard equipment*, one of the presets: 53 ft dry van, 48 ft dry van, 28 ft pup
     trailer, 26 ft box truck, 53 ft refrigerated trailer, 16 ft box truck, Cargo van, 20 ft
     shipping container, 40 ft shipping container, 40 ft high-cube container, 13.6 m European
     semi-trailer;
   - under *Your saved trucks*, a truck you saved earlier;
   - or *Custom truck: enter my own dimensions*, which opens the editor.
3. The truck is added, named after the card, and selected.

Presets are *Typical preset dimensions — verify against your equipment. Real trailers differ by
make, year and options.* Measure your equipment, correct the numbers in the editor and switch on
*Verified dimensions*. Until then the truck, its plans and its reports carry the notice.

**The truck list**

Each truck is a row; click it to use it. The … menu of a row offers:

| Entry | Effect |
|---|---|
| *Edit dimensions…* | Opens the editor |
| *Rename* | Turns the name into a field: Enter commits, Escape cancels |
| *Duplicate* | Adds a copy (*name 2*, *name 3*, …) and selects it |
| *Load earlier* / *Load later* | With more than one truck: changes the order in which trucks are filled |
| *Remove* | Removes the truck at once, without a question |

Below the list, the summary of the selected truck: *Inside L × W × H*, *Payload*, *Door W × H*,
*Usable volume*, *Built in*, the *Verified dimensions* switch and *Edit truck*. A truck that
cannot be used shows a red notice, *This truck cannot be used yet*, with the reasons.

**The truck editor**

| Part | Fields |
|---|---|
| Top | *Name*; *Verified dimensions (measured on this equipment)* |
| *Loading space* | *Inside length*, *Inside width*, *Inside height* (required); *Maximum payload* (empty: not limited); *Door opening width*, *Door opening height* (empty: as the inside); *Keep free under the roof*; *Keep free at the doors* |
| *Axles and supports* | Optional, *used to estimate how the weight is shared between the front and the rear*: *Front support (kingpin / front axle) from front wall*, *Rear axle group from front wall*, *Number of axles*, *Maximum weight on the front support*, *Maximum weight on the rear axles*, *Floor load limit* |
| *Built into the body* | Structures: *Freight is never placed inside these.* |
| Bottom | *Note* |

Structures: add one with the button for its kind (Wheel well, Refrigeration unit, Support beam,
Shelf, Raised floor, Other obstruction, Area to keep clear). Each has a *Kind*, a *Name
(optional)*, its position (*From front wall*, *From left wall*, *Above floor*) and its *Length*,
*Width* and *Height*. Except for an area to keep clear, the switch *Freight may stand on it*
allows freight on top, with *It carries at most* and *It is part of the floor*.

The truck is checked as you type; problems appear under their fields and the usable volume is
shown at the foot. *Add truck* / *Save changes* are available once the truck has no problem and
its name is valid. *Save for future use* stores the truck so that it appears under *Your saved
trucks* in every project.

### 3.2 Freight: importing

**The file**

Excel workbooks (`.xlsx`, `.xlsm`, `.xls`) and text files (`.csv`, also semicolon or tab
separated). One row per kind of freight, column names in the first row. Only **Length**,
**Width** and **Height** are required.

| Column | Meaning | Example |
|---|---|---|
| SKU | Item identifier | `PAL-4840` |
| Product description | Text | `Mixed goods on a pallet` |
| Quantity | Units of this row (1 if the column is missing) | `12` |
| **Length**, **Width**, **Height** | Size of one unit | `48`, `40`, `50` |
| Weight | Weight of one unit. Leave empty if unknown | `950` |
| Stackable | May other freight stand on it: yes / no | `yes` |
| Max stacking weight | Weight one unit can carry on top | `1000` |
| Max stacking layers | Highest stack in units, counting the bottom one | `2` |
| Upright only | Keep this side up: yes / no | `yes` |
| Allowed rotations | `any`, `upright` (may turn on the floor), `fixed` (do not turn) | `upright` |
| Fragile | Carries nothing unless a stacking weight is given: yes / no | `no` |
| Floor only | Must stand on the truck floor: yes / no | `no` |
| Destination, Delivery stop | Text; stop 1 is the first delivery | `Chicago, IL`, `2` |
| Priority | Higher numbers load first when not everything fits | `1` |
| Order number | Text; used by "keep orders together" | `SO-10021` |
| Product category | Text; used for stacking rules and colours | `Grocery` |
| Freight type | `carton`, `pallet`, `crate`, `long`, `appliance`, `furniture`, `irregular` | `pallet` |
| Handling restrictions | Text shown in the loading instructions | `Keep upright` |

Optional columns for packing and pallets:

| Column | Meaning | Example |
|---|---|---|
| Order line | Line of the order; rows with the same order number and line are one record | `2` |
| Quantity packed | Boxes packed; on a row with a pallet label, the boxes on that pallet | `12` |
| Quantity remaining | Alternative to quantity packed: boxes not packed yet | `6` |
| Packing status | `Packed` or `In Packing`, when no quantity is given | `Packed` |
| Pallet label | The pallet the boxes of this row stand on. Empty: on no pallet | `PLT-014` |
| Pallet barcode | If it differs from the label | `00123456789012345678` |
| Pallet status | `complete` or `open` | `complete` |

A line spread over three pallets is three rows with the same order number and order line, each
with its pallet label and the number of boxes on that pallet. The SKU is never used to tell
pallets or boxes apart: two pallets of one SKU are two pallets.

A size may also stand in one column (`W 33 x D 24 x H 34.5 in`, `48 x 40 x 50`).

No file yet? In step 2, *Download template:* *Excel* or *CSV* saves an empty list with four
invented example rows, in imperial or metric units according to the display units.

**Importing**

1. In step 2 click *Import Excel* (later: *Import another Excel file*), or drop the file anywhere
   in the window.
2. The import dialog reads the file. With more than one sheet, choose the *Sheet*.
3. Choose the units when they are asked for: *Unit of the size columns* and *Unit of the weight
   column*. *The file does not say its units. They are never guessed: choose them.* A unit named
   in a header (`Length (in)`, `weight_kg`) is read from there. All size columns of a file must be
   in one unit.
4. Check *Columns*: *Which column of the file holds what. Suggested from the headers.* Change a
   choice where the suggestion is wrong. Required fields are marked `*`.
5. Read the preview. Every row has a status: *OK*, *Check* (a warning) or *Error*, and the column
   *What to check* says why. The bar above counts the records, units, volume, known weight, and
   how many rows are valid, have errors, need attention, have no weight or are duplicates.
   *Show only rows with problems* narrows the list.
6. Correct errors in place: a cell with an error is a field. Type the right value and press Enter;
   the preview is worked out again. The file itself is not changed.
7. If the project already has freight, choose *Replace* or *Add to it / update*.
8. If rows still have errors, either correct them or tick *Import valid rows only*.
9. Click *Import N records*.

Nothing reaches the project before step 9, and *Cancel* leaves the project as it was.

What the import does not do: it never guesses a unit, and it never fills in a missing value. A
row without a dimension is an error. A missing weight (or a weight of 0) stays *unknown*: that
freight is planned by size only, the plan is labelled *geometry-only*, and no payload,
stacking-weight or balance figure is claimed for it.

When the file has pallet labels or packed quantities, the import also creates or updates the
pallets and the packing status (sections 4 and 5). *Replace* is refused while pallets of the
project are recorded as loaded.

### 3.3 Freight: the table

*View / edit freight* in step 2 (or *Enter freight by hand* when there is none) opens the
dialog *Freight*.

- **Edit**: click a cell, type, and press Enter or click elsewhere. Escape restores the value. A
  value that cannot be used is marked and not stored.
- **Columns**: SKU, Description, Qty, Length, Width, Height, Weight (empty: unknown), Type,
  Rotation (*Any way*, *This side up*, *Do not turn*), Stackable, Floor only, Fragile, Max stack,
  Max load, Priority, Stop, Destination, Order, Category. Click a header to sort; click again to
  reverse, a third time to switch sorting off.
- **Find**: the search field (*Search SKU, description, order…*) and the filter (*All freight*,
  *Needs attention*, *Has an error*, *Missing weight*, *Not stackable*, *Fragile*, *Floor only*).
- *Add row* appends an empty record. The bin at the end of a row removes it at once.
- *Import another file* opens the import again. *Clear all* removes every record after a
  question.

A record with an error is tinted red and cannot be planned; the icon at the start of the row
lists what is wrong. Some values come only from an import and are not editable here: the allowed
"up" sides, the maximum stacking height, the handling text, the order line and the packed
quantity.

*Changing the freight makes the current plan outdated: optimize again afterwards.*

### 3.4 Optimizing

In step 3:

1. Choose the search mode.

   | Mode | What it does | Target time |
   |---|---|---|
   | *Quick* | The most promising loading strategies only | about 2 s |
   | *Balanced* | Every strategy of the objective; the best valid plan is kept | about 10 s |
   | *Maximum Cube* | Every strategy, then those of the other objectives, then repeated runs with the freight in different orders | about 60 s |

   The time is *a target, not a guarantee: the first loading strategy always runs to the end*.

2. Choose *One truck* or *Several trucks* (section 3.5).
3. If needed, open *Advanced settings*:

   | Setting | Meaning |
   |---|---|
   | *Time limit per truck (seconds)* | Replaces the mode's target time |
   | *Objective* | What counts as the best plan. *Maximum cube (volume)* is the default; the others are Balanced overall, Maximum item count, Maximum priority, Minimum trailer length, Balanced weight, Delivery stop order, Most complete orders and Fastest loading (estimate) |
   | *Minimum support under each unit* | Share of a unit's base that must rest on something, 50 to 100 % |
   | *Support must be under the middle* | A unit must be centred over what supports it |
   | *Every unit needs a clear path from the doors* | The loading-access rule |
   | *Reach limit over freight* | How far a loader reaches over freight that is already in |
   | *Weight guard (times heavier than what is below)* | A unit weighs at most this many times each unit it rests on. Empty: off |
   | *Keep orders together* | The freight of one order number is kept together |
   | *Load in delivery stop order* | The load follows the delivery stops of the freight (stop 1 is the first delivery) |
   | *Stacking rules by category* | *Add rule*: one category *must not stand on* / *may stand on* another |

4. Click *Optimize Load*.

If the button is not available, the line under it says why, for example *Add a truck first
(step 1).*, *Import or enter freight first (step 2).* or *The truck has a problem: fix it in
step 1.*

While the search runs, the window stays usable. The panel shows *Optimizing…*, the percentage,
the current stage and *Best so far: X% cube, N of M units*. *Cancel* stops the search and keeps
the best checked plan found so far.

When the project has pallets with boxes on them, the main button reads *Plan the Load by Pallet*
and opens the Load Planner (section 7). Box-by-box planning is still there as *Plan box by box
instead (ignores the pallets)*.

**Outdated plans.** When trucks, freight or settings change after a plan was made, the plan is
marked: a banner *Freight or truck changed — re-optimize.* with *Optimize again*, the stamp
*OUTDATED PLAN* over the dimmed 3D view, and the pill *Outdated* in the results.

### 3.5 Several trucks

With *Several trucks*, *the trucks of step 1 are filled in the order listed, each with what the
earlier ones left.* Change the order with *Load earlier* / *Load later* in a truck's menu.

*Add trucks automatically until everything is loaded* repeats one truck type: choose it under
*Truck type to add* and set *Max trucks*.

Each load becomes a plan of its own. With two or more plans, tabs above the 3D view (*Truck 1*,
*Truck 2*, …) switch between them, and the results panel adds the block *All trucks*: *Trailer
loads required*, *Overall cube utilization*, *Units not loaded on any truck* and a row per load.

*Trailer loads are not fleet size: one truck can make several of these trips. This counts the
loads needed, not how many vehicles to send.*

With *One truck* (the default), as much freight as possible goes on one truck and what does not
fit is listed with the reason. Trucks are never added on their own.

### 3.6 The 3D view

The view draws exactly the coordinates that were checked.

| Action | Mouse |
|---|---|
| Turn | Drag |
| Move | Right-drag, or Ctrl-drag / Shift-drag |
| Zoom | Wheel, or drag with the middle button |
| Select a unit | Click it; click beside the load to clear |
| Name a unit | Point at it: *Step N · SKU #unit* appears at the bottom right |

Buttons above the view:

- Views: *3D*, *Top*, *Side*, *Front*, *Rear*, and *Reset camera*.
- *Colour by*: SKU, Category, Destination, Weight, Loading sequence, Freight type. The seven
  classes with the most loaded volume have their own colour; the rest share *Other*.
- See-through or solid walls; SKU labels on the freight.
- *Layer by layer*: a slider that shows the load from the floor up to a height.
- Display options: *Outlines*, *Measurements*, *Free space at the doors*, *Outline freight still
  to load*; the walls one by one (*Left wall*, *Right wall*, *Front wall*, *Rear doors*, *Roof*,
  *Floor*); *True proportions (no perspective)*.

The legend at the bottom left lists the colours; click an entry to hide or show its units.
Selecting a unit opens its details card: loading step, SKU, size as placed, weight, orientation,
distances from the walls and the floor, what it rests on, how much of its base is supported, the
weight on top, whether its path from the doors is clear, and its freight data.

All display choices are remembered.

Below the view, with a plan, a three-way switch chooses *View*, *Loading instructions* or
*Adjust manually*. In *View*, the slider and the transport buttons show the load as it grows:
*Loaded N of M*.

### 3.7 Results

The right panel, *Results · Truck N*:

| Block | Content |
|---|---|
| Summary | *Cube utilization* with the loaded and the usable volume. With known weights and a payload limit, *Weight utilization*. Otherwise *Geometry-only plan — weights not verified*, or the loaded weight without a limit |
| *Load* | *Units loaded* N of M, *Units not loaded*, *Loaded volume*, *Loaded weight* |
| *Remaining capacity* | *Volume*, *Payload*, *Length at the doors*, *Load length* |
| *Weight distribution* | *Front / rear* and *Left / right*; estimates of the weight on the front support and on the rear axles when the truck has those positions. Only when the weights are known |
| *How it was found* | The result statement, *Runtime*, *Strategy*, *Strategies tried* |
| *Validation* | *Passed* or *INVALID*, one row per check (*Pass*, *Fail (N)*, *Not applicable*), and the violations |
| *Warnings* | Most severe first: *Problem*, *Warning*, *Note* |
| *Freight not loaded* | A table: SKU, Description, Qty left, Size, Weight, Why. Or *Everything is loaded* |
| *All trucks* | With several plans (section 3.5) |
| *Adjust* | *Adjust manually* / *Finish adjusting* |
| *Export* | Section 3.10 |

Every imported unit is either on a truck or in the table of freight not loaded.

A plan that fails a check is shown as **INVALID**: *This plan did not pass the checks. Do not
load from it.*

### 3.8 Loading instructions

Switch to *Loading instructions* under the 3D view. The view shows the load up to the current
step, with the unit being loaded in yellow. The panel shows *Step N of M*, the product, and the
instruction in three lines: what to load, where to place it (distances from the front wall and
the side wall), and its size as placed. Below: handling notes, SKU, weight, *Size as placed
(L × W × H)* and orientation.

Move with the buttons (*First step*, *Previous step*, Play / Pause, *Next step*, *Last step*),
the slider, or the keyboard (section 10). The speed list sets the playback speed from 0.5× to
10×. *Print* prints the instructions of this plan.

*Viewing instructions only · nothing is recorded as loaded*: stepping through a box-by-box plan
records nothing. (Recording what is loaded is done by pallet, in Loading Mode.)

### 3.9 Adjusting a plan by hand

Switch to *Adjust manually* (under the 3D view, or in the results panel).

1. Click a unit in the 3D view.
2. Change it:
   - type its position: *From front wall*, *From left wall*, *Above floor*;
   - or use the six move buttons (toward the front wall, the doors, the left wall, the right
     wall, up, down); *Step* sets how far one press moves;
   - choose another orientation from the list (only those the freight allows);
   - *Lock position* / *Unlock*;
   - *Remove from plan*: the unit moves to the freight not loaded.
3. Every change is checked at once. The pill reads *Valid* or *INVALID · N violations*, and the
   violations are listed: *This arrangement breaks the loading rules*.

*Undo* (Ctrl+Z) and *Redo* (Ctrl+Y) go through up to 100 states. *Lock all* and *Unlock all* act
on every unit.

*Re-optimize the rest* keeps the locked units in place and plans everything else again. Lock at
least one unit first. If an unlocked unit carries a locked one, the program asks to lock it too.

Adjustment is by coordinates and buttons, not by dragging in the 3D view. An adjusted plan is
marked *adjusted by hand*. Changing trucks, freight or settings leaves adjust mode.

### 3.10 Exports and printing

In the results panel, under *Export*:

| Button | Result |
|---|---|
| *PDF report* | A report in letter landscape with the figures of each load, the picture of the trailer and the loading steps |
| *Excel report* | A workbook with the sheets *Optimization summary*, *Truck information*, *Loaded freight*, *Unplaced freight*, *Loading sequence*, *Placement coordinates*, *Validation warnings* |
| *CSV assignment* | One row per unit of freight: where it is, or why it was not loaded |
| *PNG image* | The picture of the plan on screen |
| *Print instructions* | The loading instructions of all plans, opened in the system's web browser with its print dialog |
| *Save project* | The same as *Save* |

Each file export asks where to save. Reports use the display units. Every report carries the
notice: *Planning aid. This report is not a certification of cargo securement, road safety or
legal axle weights. The result is the best valid plan found within the search limits, not a
proven optimum.*

Exporting an invalid or an outdated plan asks for confirmation, and the export stays marked.

---

## 4. Freight section: packing status

The Freight section shows how much of the manifest is packed. It does not change sizes, weights
or handling rules; those are edited in the Truck section.

With no freight: *Import a manifest* (the same import as in section 3.2) or *Enter freight by
hand*.

**Totals** at the top: *Boxes on the manifest*, *Packed*, *In Packing*, *On pallets*, *Packed, on
no pallet*, *Orders*. If the counts contradict each other, a red notice says *The freight count
does not add up*.

**The list** can be shown by *Order lines* or by *Orders*, filtered by status (*All statuses*,
*In Packing*, *Packed*) and searched (*Search order, SKU, destination*).

To record packing:

- **One line**: type the number of packed boxes in the *Packed* column and press Enter. It cannot
  be lower than the number of boxes already on pallets.
- **Several lines or orders**: tick the rows (or the box in the header for all), then *Mark
  Packed* or *Mark In Packing*.

*A line is Packed when all its boxes are packed.*

At most 400 rows are shown at a time; search or filter to narrow the list. The buttons act on
every selected row.

---

## 5. Pallets section

*A pallet is identified by its own label. A SKU never identifies a box or a pallet.*

### The list (left)

- **New pallet**: type a label (or leave it empty to have one generated) and click *New*.
- **Find**: *Scan or type a pallet label, SKU or order*. Scanning a label and pressing Enter
  selects that pallet. The filter offers *All pallets*, *In Packing*, *Packed*, *Loaded*, *With an
  exception*, *Emptied by a consolidation*.
- **Several pallets at once**: tick them, then *Mark Packed* or *In Packing*.
- *Labels* prints the labels of the ticked pallets, or of all. *Excel* saves the pallet workbook.

Status pills: packing is *Packed* or *In Packing*; loading is *Not Ready*, *Ready to Load*,
*Assigned*, *Loaded* or *Exception*.

**Simulated picking** is *for trying the planner without real pallet data: puts the boxes that
are on no pallet on random, partly filled pallets labelled SIM-. Recorded pallets are never
changed.* Set a *Seed*, click *Simulate*; *Remove* takes the simulated pallets away again.
Simulated pallets are marked *SIMULATED* everywhere.

### One pallet (right)

Click a pallet. Its page shows:

- The label (click it to rename), the status pills, *Mixed SKU* / *Single SKU*.
- *Mark Packed (complete)* or *Reopen (In Packing)*.
- A 3D view of the pallet, with a *Build step* slider that shows the boxes in building order. The
  caption says what the picture is: *Confirmed arrangement*, *Estimated arrangement — nobody
  recorded how this pallet is built*, or *Proposed arrangement (not applied)*.
- The facts: *Outline* with its source (*measured*, *from the confirmed arrangement*, *ESTIMATE,
  not measured*), *Boxes*, *Box weight*, *Pallet (tare)*, *Gross weight*, *Carries on top*,
  *Stack*, *Destination*, *Orders*, *Source*.
- *Contents*: the boxes on the pallet by line.

**Putting boxes on a pallet**: choose a line under *Add boxes of…*, type the number of boxes,
click *Add*. The list shows for each line how many boxes are not on a pallet.

**Moving boxes**: *Move…* in a row of *Contents*: the number of boxes and where to (*Off the
pallet*, or to another pallet), then *Move*.

**Measured size, weight and stacking**: open this block and enter what was measured: *Measured
length*, *Measured width*, *Measured height (with pallet)*, *Weighed gross weight*, *Can carry on
top* (*Enter it to allow a verified double stack*), *Stacking* (*By its contents* / *Nothing on
top*) and *May stand on another pallet*. Until a size is measured it is an estimate and is
labelled so. The weight of the pallet itself is not assumed: until the tare is entered (in the
Load Planner, *Pallet weight (tare)*), gross weights are *not known*.

**Optimize Pallet** proposes a better arrangement of this pallet's boxes. The card compares *Now*
and *Proposed* (loaded height, space used, layers, top surface covered, gross weight) and lists
the build steps. *A heuristic result, not a proven optimum. Nothing is recorded as rearranged
until you confirm that the pallet was physically rebuilt this way.* After rebuilding the pallet,
click *Confirm: rebuilt this way*; otherwise *Reject*.

**Exceptions**: *Report an exception…*, choose the reason (Freight is damaged, Freight is
missing, On hold, Other problem) and *Mark*. A pallet with an exception is left out of
consolidation and of loading plans until *Clear the exception*.

**Stacks**: a pallet that stands on another or carries another says so under *Stack*. *Unstack*
records that the two were taken apart.

**Deleting**: the bin asks *Delete pallet <label>?* Its boxes stay on the manifest as packed
boxes on no pallet.

**Loaded pallets** cannot be edited. *Record unloading* records that the pallet was taken off the
trailer.

---

## 6. Consolidation section

Consolidation combines partly filled pallets. The result is always a proposal first; the pallet
records change only when a person confirms that the work was done.

### Making a proposal

1. Under *Pallets to consolidate*, tick the pallets, or click *All eligible (N)*. With more than
   one destination, a filter narrows the list. Loaded pallets and pallets with an exception
   cannot be chosen; the list says why a pallet is not eligible.
2. Under *How*, choose the strategy:

   | Strategy | What it does |
   |---|---|
   | *Stack Whole Pallets* (default) | Complete pallets are set on top of each other and banded together. No box is moved by hand. Only pairs that pass the stacking checks are proposed |
   | *Balanced* | Weighs pallet count, handling work and how the result loads into the selected truck |
   | *Minimum Pallets* | The fewest pallets the checks allow |
   | *Maximum Pallet Utilization* | The densest pallets: the least empty space inside each pallet's outline |
   | *Minimum Handling* | Empties whole pallets onto others and moves as few boxes as possible |
   | *Best Trailer Fit* | Tries each result in the selected truck and keeps the one that loads the most freight, even when that means more, shorter pallets that can be double stacked |

3. Optional: *Target number of pallets*; *Allow different destinations on one pallet* (off by
   default: pallets with different destinations are not combined); *Keep orders on separate
   pallets*.
4. Click *Consolidate N pallets*. At least two pallets must be chosen. The calculation runs in
   the background and can be cancelled: *Cancelled. Nothing was changed.*

### Reading the proposal

The plan is marked *Proposed — nothing changed*. It shows:

- the statement of what was found;
- for box-moving plans: *Pallets A → B* and *Boxes to transfer*, with an assumed time by hand;
  for stacking plans: *Floor positions A → B* and *Boxes moved by hand 0*;
- *Tallest pallet*, *Gross weight* (*weights known* or *NOT validated*);
- *In the selected truck (forecast)*: how the pallets load as they are and after the
  consolidation;
- the list *Transfers* ("Transfer 6 boxes of A-100 from PLT-001 to PLT-004") or *Stacks to build*
  ("Set PLT-002 on top of PLT-001 and band them together"), with *UNVERIFIED* where a stack could
  not be verified;
- *Resulting pallets*: click a row for its contents and a 3D view of how it is built;
- *What was compared*, when several approaches were tried.

To change a proposal, change the pallets, the strategy or the target on the left and consolidate
again: the new proposal replaces the old one.

### Approving and carrying out

1. *Approve* the proposal, or *Reject* it. *Nothing is moved by approving.* (For stacks: *Nothing
   is stacked by approving.*) A plan that failed its checks cannot be approved.
2. *Transfer list* prints the list for the floor.
3. Do the work. Tick each transfer or stack as it is done (*Tick all* ticks every row).
4. When every row is ticked, click *Confirm transfers carried out* or *Confirm stacks built* and
   answer the question. *Confirm only when the boxes physically stand on the pallets named* (for
   stacks: when each upper pallet physically stands on the pallet named and the two are banded
   together).

Only then do the records change: boxes move, emptied pallets become empty, new pallets appear,
stacks are recorded. Emptied pallets keep their labels in the records, as empty, so every box can
be traced. After a confirmed box-moving plan, *Labels* prints the labels of the resulting
pallets.

A stack that was built is planned as one column in the trailer whatever the stacking mode, and
is loaded as one move. It can be taken apart again with *Unstack* in the Pallets section.

To rearrange the boxes of a single pallet, use *Optimize Pallet* in the Pallets section.

---

## 7. Load Planner section

The Load Planner plans the trailer from pallets, *by the same engine and under the same checks as
a box-by-box plan*. It uses the truck selected in the Truck section.

### Settings (left)

**Truck.** The selected truck. Without one: *No truck yet. Add one in the Truck section.*

**Planning mode.**

| Mode | What is planned |
|---|---|
| *Plan by Truck* | *The whole manifest. Pallets that are not ready get a reserved, forecast position.* Pallets still in packing and boxes not yet on a pallet get forecast positions, drawn and listed differently, which are not loading instructions |
| *Plan by Packed Status* | *Only pallets confirmed as Packed. Nothing in packing is planned.* |

**Reserve.** In *Plan by Packed Status*, the check box *Reserve Space for Incoming Freight*:
*Ready pallets load first; the rest of the manifest is fitted behind them as a forecast.*

**Stacking.**

| Setting | Meaning |
|---|---|
| *Single Stack Only* | Every pallet stands on the trailer floor |
| *Double Stack Allowed* | Pallets are stacked two high wherever the stacking checks allow it |
| *Automatic Stack Selection* | Stacks only as many pallets as are needed to load the freight, and keeps the rest on the floor |
| *Stack only pallets of one destination* | Both pallets of a stack go to the same destination |
| *Allow unverified stacks* | *Stacks without known weights or load-bearing information. They are marked UNVERIFIED and are not a validated arrangement.* |
| *Clearance above a stack* | Space kept free above a stack |

A pallet goes on another only when the lower one's load-bearing capacity is known and the
height, footprint, level top, weight order and destination checks pass. Without that information
no stack is made, unless unverified stacks are allowed. A partial top layer can carry a pallet
when it covers at least 45 % of the deck and leaves no strip wider than 25 cm unsupported; how
much it carries still comes from the entered capacity or the boxes' ratings.

**Volume goal.** *Volume goal for a truck*: the freight volume (boxes only) a truck is meant to
carry, in cubic feet or cubic metres. *The plan is compared with this figure. It does not limit
what is loaded. Plan again after changing it.* Leave it empty for no goal.

**Airbags.** *Airbag from gap* and *up to*: a gap in the plan at least this wide gets airbags;
each airbag fills up to the second value (4 in and 18 in, or 10 cm and 45 cm, until you type
others). The two widths are kept while the program is open; they are not part of the project
file.

**Pallet type.** One standard pallet for the project: *Length*, *Width*, *Pallet height (deck)*,
*Max loaded height*, *Pallet weight (tare)* (*Not entered: gross weights are unknown*), *Max gross
weight*, *Equipment lifts up to*, *Equipment lift height*.

Then click *Plan the load* (later: *Replan the load*). The calculation runs in the background
and can be cancelled.

### What goes into a plan

- The pallets as they are recorded.
- An *approved* consolidation that is not carried out yet is planned as the load will be after
  the transfers; those pallets are forecasts and cannot be confirmed as loaded until the transfers
  are confirmed. A consolidation that is only proposed changes nothing.
- A stack that was built and banded is one column.
- Freight that fits on no pallet of the project's pallet type is placed as loose freight on the
  trailer floor, by its own size and its own stacking rules. Loose pieces may stand on other
  loose pieces, never on or under a pallet.
- Pallets with an exception are left out.

### Reading and approving the plan

The trailer is drawn with every pallet as its deck with its boxes on it, coloured by status;
forecasts are see-through. Click a pallet to select it in the list, and the other way round.

The plan panel shows:

- *New plan — not approved* or *Approved plan, version N*; *Passed the checks* or *FAILED the
  checks*; the statement.
- *Result*: *Pallets with a position*, *Double stacks*, *Ready to load now*, *Floor used*,
  *Volume goal* (planned volume, share of the goal, *goal reached* or how much is short, and how
  many truckloads all the freight is at that goal), *Volume used (boxes only)*, *Volume used
  (pallet outlines)*, *Volume free*, *Trailer volume (usable)*, *Weight*, *Balance front / rear*.
- The list of checks: ✓ passed, – passed but not verified, ✗ failed.
- *Airbags*, when the plan leaves big gaps (see below).
- *Left out, and why*.
- *Pallets in loading order*, each with its position in words.
- *Version history*.

For a new plan: optionally type a *Reason for this version (optional)*, then *Approve this plan*
or *Reject*. A plan that failed its checks cannot be approved. For the approved plan: *Go to
Loading Mode* and *Print the steps*.

### Airbags

Where a plan leaves empty floor inside the load (between two neighbouring pallets or pieces of
loose freight, between freight and a side wall or the front wall, or a hole in the middle of the
load), the Load Planner fills it with airbags (inflatable dunnage bags):

- The tile *Airbags* in *Result*: how many, and the space they take up in total, in cubic feet
  or cubic metres, and in how many gaps they stand.
- The block *Airbags*: one row per bag with its number (A1, A2, … from the front to the back,
  from the left to the right), what it stands between, the width of the gap and how many bags
  share it side by side, the size of the space the bag fills (length × width × height) and its
  volume.
- In the trailer view the airbags are solid boxes in a bright colour of their own, named
  *Airbag* in the legend. With the labels switched on every bag carries its number. The line
  under the view counts them apart from the units: *150 of 150 units shown · 14 airbags*.

The program looks at the floor from the front wall to the rear end of the rear-most freight.
Every empty rectangle of it that is at least *Airbag from gap* wide (and at least 30 cm, 12 in,
long) is a gap. The airbags of a gap press across its smaller side, across the trailer or along
it. One airbag fills *up to* the second width; a wider gap gets several of equal thickness side
by side (a gap of 30 in with 18 in per airbag: two of 15 in), so a big hole is filled
completely. When a gap takes more than three, the block says so: *N large gaps need more than
three airbags each: consider blocking or bracing as well.* A long gap is divided where its
neighbours change, and every bag is as high as the lowest freight standing directly beside it.
A stack counts as one column; where a piece higher up in a stack reaches out over a gap, the bag
ends below it. Beside the last freight of the load, where nothing stands behind, the bags go
across the trailer. The free length behind the load, towards the doors, and the space above
the freight are not gaps, and floor narrower than *Airbag from gap* is left as it is. Built-in
structures of the truck are not walls for this: their floor is simply not empty.

*Airbag positions are a planning suggestion from the plan's geometry. Follow your approved
securement procedure.* The plan itself, the project file, Loading Mode, the printed steps and
the pallet workbook are the same with or without airbags.

### Review and replanning

When freight, pallets or the truck change after approval, the plan is marked: *The approved plan
needs review*, with the reasons. *Replan — loaded pallets stay where they are* makes a new plan
around what is already on the trailer. The new plan is shown beside the approved one (*New plan
(not approved)* / *Approved plan, version N*) with what would change, and becomes the next
version when approved.

---

## 8. Loading Mode section

Loading Mode follows the approved pallet plan one move at a time. Without one: *No approved
loading plan*, with *Go to the Load Planner*.

**Left**: *Loading sequence · version N*, the progress (*K of N moves confirmed loaded*) and the
steps. A stack that was built and banded before loading is one step, shown as *lower + upper*.
Each step is *loaded*, *Next* or *Not ready*.

**Middle**: the trailer as loaded so far. Below it, *Empty truck*, *Previous step*, a slider,
*Next step* and *The whole plan* look at any step of the sequence; *As loaded now* returns to the
present state. Looking at a step confirms nothing.

**Right**: the step to do: the label in large type, the position (from the front wall, from the
left wall, on the floor or on top of which pallet), whether to turn the pallet a quarter, its
outline, gross weight, number of boxes and destination.

### Confirming a pallet

Load the pallet where the plan says, then confirm it in one of two ways:

- scan or type its label in *Scan or type the pallet label* and press Enter (or *Confirm*). The
  barcode works as well; capitals do not matter;
- or click the large button *<label> is loaded as shown*.

*Confirm only when the pallet physically stands at the position shown. Nothing is marked as
loaded automatically.* A pallet out of turn is refused with the reason. For a banded stack either
label confirms both pallets.

When the next position is for freight that is not ready: *The next position is for freight that
is still in packing or not built yet. Do not load anything into it. Wait for it, or switch to
Plan by Packed Status and replan with what is ready.*

### When things go differently

| Situation | What to do |
|---|---|
| The pallet was put somewhere else | *Record the actual position…*: enter *From the front wall*, *From the left wall*, whether it is *Turned a quarter*, and whether it stands *On the floor* or on top of a loaded pallet. The position is stored as the pallet's real place; the plan then needs review and a replan around it |
| The pallet cannot be loaded | *Cannot load it: report an exception*: the pallet is put on hold and left out of the plan, which then needs review |
| A pallet was confirmed by mistake, or taken off again | *Record that <label> was unloaded* |
| The plan needs review | Loading does not go on: *Replan in the Load Planner* |

When every planned pallet is confirmed: *Every planned pallet is confirmed loaded. Check the
securement of the load before the doors are closed.*

*Print* prints the loading steps.

### The loader's phone

The loader can follow the plan and confirm pallets on a phone, standing at the trailer. Nothing
is installed on the phone: it opens a page that this program serves.

**Switching it on.** In Loading Mode click *Phone* (beside *Print*). In the dialog *Loader's
phone* switch on *Show the plan on phones in this network*. The dialog then shows *On · port N*,
a QR code and the *Address of the page*. Scan the code with the phone's camera, or type the
address into the phone's browser (*Copy* puts it on the clipboard). The dialog can be closed;
the page stays on.

- The phone must be on the same network as this computer, usually the same Wi-Fi. The page does
  not work over mobile data or from another network.
- The first time, Windows may ask whether the program may be reached from the network. Allow it
  for **private networks**. If the question was answered with no, or never appeared and the
  phone cannot open the page, allow the program in *Windows Security → Firewall & network
  protection → Allow an app through firewall*. Windows applies the permission per kind of
  network: if it lists this Wi-Fi as *Public*, either set the Wi-Fi to *Private* in the Windows
  network settings (the usual choice for a network of your own) or tick *Public* for the
  program as well. A guest Wi-Fi that keeps devices apart also keeps the phone from reaching the
  computer, whatever the firewall allows.
- If the computer has more than one network address, the dialog lists the others to try.
- *Anyone on this network who has the address can confirm pallets as loaded until you switch it
  off.* The address contains a long random part and is a new one every time it is switched on.
  The connection is not encrypted; use it on a network you trust.
- The page is switched off when you switch it off, when another project is opened or a new one
  is started, and when the program closes. Nothing is served before you switch it on.
- Confirmations change the project in the window exactly as confirming there does. Save the
  project as usual; the phone saves nothing.

**On the phone.** From top to bottom:

- the project and truck, *Step K of N*, the progress, and the weight and volume loaded so far;
- the next step: the label in large type, what it is (a pallet, a banded stack of two, loose
  freight), where it goes (*On the floor* or on top of which pallet, the distance from the front
  wall and from the left wall, and the distance left to the right wall), whether to turn it a
  quarter, its size, gross weight and boxes, the warnings of the plan, and for a stack whether
  it is a *Verified stack*, an *UNVERIFIED stack* or a *Forecast stack*;
- the button *Loaded*. Tap it when the pallet physically stands at the position shown. The
  program records it exactly as *<label> is loaded as shown* in Loading Mode does, and the
  window shows it at once. When the program refuses (a pallet out of turn, a plan that needs
  review, freight that is not ready), the page shows *Not recorded* with the program's reason;
- the trailer, in three views: *3D*, *Top* (from above: the front wall at the top, the doors at
  the bottom) and *Side* (seen from the left wall). The colours are those of the 3D view in the
  window, and *Pallet status* below the picture names them: what is confirmed loaded is solid
  green, the next pallet has its colour and a frame with the number of its step, what is still
  to load is see-through, and an airbag is see-through until it is due. In *Top* and *Side* the
  numbers are the steps. *Show the whole trailer* and *Show the next step* choose how much of
  the trailer the *3D* and *Top* views show. Tap a pallet or an airbag for its details;
- *Something not right?*: *Record that <label> was unloaded* for the pallet loaded last (after a
  question), and *Cannot load <label>: report a problem*, which puts the pallet on hold as
  *Cannot load it: report an exception* does in Loading Mode, with the note *Reported from the
  loader's phone* and what the loader typed;
- the airbags of the plan, and the complete list of steps.

In the *3D* view, drag with one finger to turn the trailer, pinch with two fingers to come
nearer or go farther, move two fingers together to move the picture, and tap twice to set the
view back. The view follows the next step as the load goes on and keeps the turn and the
distance you chose. A finger that starts on the picture moves the picture and not the page: to
scroll the page, start beside or below it. A pallet is drawn as its deck and one block of its
outside size, not box by box as in the window. On a phone that cannot draw 3D the page opens
with *Top*.

The page has the look of the window, light or dark as the phone is set.

What is confirmed in the window appears on the phone within a few seconds.

**Airbags on the phone.** The page lists the airbags of the plan (see
[Airbags](#airbags)) with their total number and volume, and draws them in the trailer. *An
airbag is listed as due once every pallet next to its gap is confirmed loaded*: it then appears
above the next step as *Place this airbag now*. *Placed* is a tick on that phone only, so that
the loader can keep track; it is not recorded in the program. The phone uses the standard
widths (a gap from 4 in / 10 cm, one airbag up to 18 in / 45 cm), not widths typed into the Load
Planner for the session. Airbag positions are a planning suggestion from the plan's geometry;
follow your approved securement procedure.

**When the connection is lost.** The page says *No connection* and *The desktop program cannot
be reached*, with the time of the plan it still shows. It keeps showing that plan, but it does
not keep confirmations for later: a tap on *Loaded* that does not reach the program is answered
with *The desktop program could not be reached, so this was NOT recorded. Check the connection
and tap again.* After the page was switched off in the program the phone says *This address no
longer works*; switch it on again and scan the new code.

**Without a connection at all.** *Save page for offline use* in the dialog writes one file,
*<project> - loading on the phone.html*, with the plan as it is at that moment. Send it to the
phone (e-mail, a cable, a shared folder) and open it there. It shows the same page with the
banner *Not connected to the desktop — ticks are kept on this phone only*: *Loaded* then only
ticks the step on that phone, in the order of the plan, and nothing reaches the program. Confirm
the pallets in Loading Mode afterwards. A later change of the plan is not in a file saved
earlier: save it again.

**Measuring with the phone's camera.** The loader can measure a pallet or a box with one photo.
A photo by itself has no scale: something of known length must be part of it. Here that is the
height at which the loader holds the phone above the floor, set once on each phone.

* *The height of the phone.* The first time, the page asks *How high do you hold the phone?*
  Hold the phone upright in front of your eyes, as you will for every measuring photo (eye level
  is the height a person repeats best), and measure from the floor to the phone's camera. Type
  it; the phone keeps it. *Change* on the next screen opens it again. Instead of typing it,
  *Find it from a pallet of known size* works it out: photograph an empty pallet (or anything
  box-shaped on the floor whose length and width you know), check its corners, type its true
  length and width, and the page says how high the phone was held. Every size the program
  measures is wrong by the same share as this height: 3 cm (1.2 in) in 160 cm is about 2 %, or
  about 1 in on a 48 in pallet. A loader who uses another person's phone must set their own.
* *Taking the photo.* On the card of the next step tap *Measure <label> with the camera* (or
  *Add a box*, lower on the page). The pallet must stand on the floor. Stand back at one of its
  corners, so that two sides show (and the top, if you are taller than it), with all of it in the
  picture and the floor around its foot; it should fill about half of the picture. Hold the phone
  upright at your set height and use the main camera at 1x: no zoom and no wide angle. A photo
  that the phone marks as zoomed or as taken with another lens is sent back.
* *Checking the corners.* The page shows the photo with the box drawn on it in yellow, its
  corners as handles (blue: the three where it stands on the floor), and length, width and height
  with how far each may be off. Check that the lines lie on the edges. If they do not, drag the
  corners; a circle shows the place enlarged, and the drawn box follows. The program finds the
  box by its colour against the floor. That works for a plain box on a floor of another colour
  and fails for film-wrapped or grey freight, and where other freight of the same colour shows
  behind it; then it says *Place the corners yourself* and the six corners must be dragged into
  place. Corners that do not make a box standing on the floor give no size. Then tap *The corners
  are right*; the summary and everything after it are as described below.
* *How exact one photo is.* Less exact than the measuring card. With the corners placed well, a
  48 × 40 × 50 in pallet photographed from 2 to 3 m is usually within 1 to 1.5 in on each side,
  and the page states the allowance. Most of it comes from the height of the phone; the rest from
  the corners and the lens. Not covered by the allowance: a floor that slopes or steps between
  you and the pallet, a pallet that leans or bulges, standing on something, and holding the phone
  at another height than the one set. For a pallet that must fit to the inch, use the measuring
  card or a tape measure.

**The measuring card: the more exact way.** *More exact: with the measuring card* on the same
screens uses two photos and a printed card instead of the height of the phone: a black square
frame of 150 mm with a code in it, which lies on the face that is photographed. The size then
does not depend on how the phone is held, and the box need not stand on the floor.

* *Printing the card.* In the dialog *Loader's phone*, *Measuring card · Letter* or *Measuring
  card · A4* saves a one-page PDF. Print it at 100 % (*actual size*, not *fit to page*) and check
  it with a ruler: the page has a line of exactly 100 mm and one of exactly 4 in. If they are not
  that long, every measurement will be wrong by the same share. Cut the card out along the dotted
  line or use the whole sheet; glue it on cardboard so that it stays flat.
* *Measuring with the card.* Tap *Measure <label> with the camera* (or *Add a box*) and then
  *More exact: with the measuring card*. Lay the card flat on one face, photograph the whole face with the card on it (all four
  corners of the face in the picture, as straight on as possible), and wait a few seconds. The
  page shows the photo with a yellow outline on the face, the card marked in green, and the two
  sides it measures with how far each may be off. Check that the outline lies on the four corners
  of the face. If it does not, drag a corner; a circle shows the place enlarged. The program
  proposes the outline and often gets it wrong on taped, printed or cluttered faces, so this
  check is not optional. When the program doubts its own outline it says *Place the corners
  yourself*. Then tap *The outline is right: next face*, move the card to a face that meets the
  first in an edge, and do the same. The summary shows length, width and height (*Another side is
  the height* turns them), what the plan has now, and what the plan will say to the new size.
  Nothing is recorded until *Use this size for <label>* is tapped.
* *What it does to the plan.* The size is recorded exactly as if it were typed into the measured
  fields of the pallet in Pallets. If it differs from the size the plan was approved with, the
  plan needs review, as after any such change: loading does not go on, on the phone or in the
  window, until the plan is made and approved again on the desktop (section 7, *Review and
  replanning*). The page says so before the tap and after it.
* *Adding a box.* *Add a box: measure it with the camera*, lower on the page, measures a box in
  the same way and adds it to the freight list as a new line, with a name, an optional code,
  the quantity, and the description *Measured with the camera of the loader's phone on <date>*.
  A box added like this is not in the approved plan; the plan has to be made again to take it in.
* *The weight.* A weight is never measured or estimated. If the photos show text with a weight
  and its unit (*GROSS WT: 35.5 LB*, *G.W. 16 kg*, *Net 14 kg*), the page offers it with the text
  it was read from, and says whether the text calls it gross or net. Compare it with the box
  before tapping it: text recognition can lose a decimal point. The weight field can also be
  typed, or left empty. Reading text uses the text recognition of Windows; where Windows has no
  language installed for it, the page says so and the size is still measured.
* *A code on the box.* A barcode or QR code in the photo is offered as the code of a new box. If
  it is the label of another pallet of the plan, the page warns.
* *Without the card, or when a photo does not work.* *Type the size instead* opens the same
  summary with empty fields. *Only this one face* uses one photo and leaves the third side to be
  typed.
* *How exact it is.* With the card printed at the right size, lying flat, and the corners placed
  well, the sides are usually within a few millimetres on a carton and within one to two
  centimetres on a pallet face; the page states the allowance for each side, which grows when the
  card is small in the picture or seen at a slant. The program refuses to measure when the card
  is too small in the photo (under about 60 pixels) or seen too much from the side (over about
  60°). Not covered by the allowance: a card printed at the wrong scale, a card that is bent or
  not on the face, a bulging or leaning face (a photo measures the flat face the card lies on),
  and the distortion of a wide-angle lens near the edge of the picture. A pallet that must fit
  to the centimetre should be checked with a tape measure.
* *What cannot be measured from the phone.* A stack that goes in banded (measure each pallet
  before banding, in Pallets), loose freight (its size is the size in the freight list), a pallet
  that is not built or still in packing, and a pallet already recorded as loaded. The page gives
  the reason. The saved offline page cannot measure at all, because the photo is looked at by the
  desktop program.
* *Photos are not kept.* A photo is sent to the desktop program, looked at, and discarded. It is
  not stored in the project or anywhere else.

The phone shows the planning-aid notice of every screen. It never says that a load is safe.

### Scan Box: measuring a box with the phone

Wherever the size of a box is typed, it can be measured instead with the Android app
*WarehouseCube Scan*: the loader points the phone's camera at the box, the app works out length,
width and height, and the confirmed size is filled in. Nothing is typed and nothing is laid
beside the box. The app, the phones it runs on, how to install it and what it cannot do are in
[scan-app.md](scan-app.md). **The app has not been tried on a phone yet: check the first sizes it
gives against a tape measure.**

* **Freight table.** *Scan box* above the table opens a panel beside it. It switches the page
  for phones on if it is off (the same page as *Loader's phone*: anyone on the network who has
  the address can use it until it is switched off), and shows a code and the address. Choose what
  the scan is for: the freight line you were in last, or *A new freight line for every scan*. In
  the app tap *Computer* and point the camera at the code. Each size the loader confirms is
  filled into length, width and height of that line, or added as a new line named *Scanned box*,
  exactly as if it had been typed: volumes, the checks and the note that the plan is outdated
  follow as usual. The panel shows what arrived and the scan quality. *Close* ends it, and
  switches the page for phones off again if the panel had switched it on.
* **Pallets.** *Scan box* above the measured fields of a pallet does the same for that pallet:
  the size is recorded as its measured length, width and height (a weight that was weighed stays),
  and an approved plan that no longer matches needs review, as with a typed size.
* **Loader's phone.** The page has *Scan Box* on a step that can be measured and under *Add a
  box*, and a card at the top while the computer waits for a size. The button opens the app. On a
  phone without the app the page says so; measuring from a photo works without it. An iPhone has
  no such app.

In the app the box is drawn as a wire frame with its sizes: yellow while it needs more, green
when the measurement is steady, red when it is not to be trusted. The line at the top says what
to do (move closer, show the top and two sides, move slowly around the box, improve lighting).
With several boxes in view, tap the one to measure. *Confirm Measurements* shows the size with
its volume and the scan quality, in inches, feet, centimetres or metres; from there it is sent,
adjusted by hand, or scanned again. A box that is not found can be measured by setting four of
its corners by hand in the camera picture. The scan quality is *High*, *Medium* or *Low*, never
a percentage, and a size whose numbers were changed by hand is recorded as such.

What it cannot tell: a box standing flush on a pallet of its own size from the pallet under it
(check the height), and boxes of one height pushed together without a gap from one box.

---

## 9. Results section

One page of figures for the pallet workflow.

- The accounting line: *Every box is accounted for: N on the manifest = N on pallets + N packed
  on no pallet + N still in packing.* Or, in red, *The freight count does not add up*.
- *Packing and pallets (as recorded)*: *Boxes*, *Packed*, *In Packing*, *Pallets*, *Pallets
  loaded*, *Exceptions*. A warning appears when simulated pallets are among them.
- *Consolidation*: *Pallets eliminated (confirmed)*, *Pallets that would be eliminated
  (proposed)*, *Boxes still to transfer*.
- *Trailer, planned from pallets*: the statement and a table with three columns:

  | Column | Meaning |
  |---|---|
  | *Actual* | What is confirmed loaded |
  | *Loadable now* | Loaded plus ready pallets |
  | *Forecast final* | With the freight that is not ready yet |

  and the rows *Boxes*, *Product volume* (boxes only, each counted once), *Product cube
  utilization* (product volume ÷ usable trailer volume) and *Pallet outline cube utilization*
  (includes the pallets themselves and the air inside their outlines).
- Further figures: *Pallets with a position*, *Confirmed loaded*, *Reserved positions*, *Double
  stacks*, *Floor positions*, *Length left at the doors*, *Weight*, *Front / rear*, *Left /
  right*.
- *Pallets without a position*, with the reason for each.

*Export to Excel* saves the pallet workbook: *Summary*, *Pallets*, *Pallet contents*, *Freight
status*, *Box to pallet*; with an approved plan also *Pallet loading sequence*, *Pallets not
loaded* and *Plan versions*; and *Consolidation transfers* and *Activity*. *Print the loading
steps* prints the steps of the approved plan.

Results of box-by-box plans are in the Truck section.

---

## 10. Keyboard shortcuts

| Keys | Where | Action |
|---|---|---|
| Ctrl+S | Everywhere | Save the project |
| Ctrl+Shift+S | Everywhere | Save as |
| Ctrl+O | Everywhere | Open a project |
| Ctrl+Z | Truck section, adjusting | Undo |
| Ctrl+Y or Ctrl+Shift+Z | Truck section, adjusting | Redo |
| → or ↓ | Truck section, loading instructions | Next step |
| ← or ↑ | Truck section, loading instructions | Previous step |
| Home / End | Truck section, loading instructions | First / last step |
| Space | Truck section, loading instructions | Play / pause |
| Enter | A field | Commit what was typed |
| Escape | A field | Restore the old value |
| Escape | A dialog | Close it without changing anything |
| Enter | Pallet search, Loading Mode scan field | Select / confirm the scanned label |

The shortcuts of the Truck section do not act while a dialog is open or while you are typing in
a field. The camera of the 3D view is moved with the mouse only.

## 11. Limits

| What | Limit |
|---|---|
| Import file | 60 MB; 20,000 rows per sheet; the preview shows the first 2,000 rows (all rows are imported) |
| Freight | A dimension up to 3,000 cm, a unit weight up to 100,000 kg, 100,000 units per line, 50,000 units per optimization |
| Optimization | Time limit 0.2 to 1,800 s; 1 to 200 trucks (20 by default); supported share 50 to 100 % |
| Project | 200 MiB file; 10 recent projects |
| Pallets | 2,000 per project; label up to 64 characters; 30 plan versions; stacks two high |
| Freight section | 400 rows shown at a time |
| Loader's phone | One approved plan, the one of the open project; phones in the same local network only; not encrypted; a request of at most 4,096 bytes |
| Barcodes on printed labels | Labels of 1 to 32 characters out of digits, capital letters, `- . $ / + %` and the blank get a Code 39 barcode; other labels are printed without one and typed in Loading Mode |

Results are heuristic: the best valid plan found within the search limits, not a proven optimum.
Freight is planned as rectangular boxes; irregular freight by its outer box. See also the
[known limitations](../README.md#known-limitations) and the
[safety notice](../README.md#safety-notice).
