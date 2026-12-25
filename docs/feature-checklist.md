# WarehouseCubeApp feature checklist

Acceptance list for the Java/JavaFX rewrite. It records what the original application (WarehouseCubeApp 1.1.1: Python backend, React and three.js interface) does, item by item, so that each item can be ticked when the rewrite does the same.

How to read it:

- Every item is a check box. An item is done when the rewrite behaves as described, with the same wording where a text is quoted.
- Source locations are paths in the original repository (`WarehouseCubeApp`), as `file:line`, `file:from-to` or a file with a function name. Paths starting with `frontend/src/` are the interface, `src/wcapp/` the backend, `src/packing/` the packing engine. Line numbers are those of version 1.1.1 (commit `75f7edd`).
- `data-testid` values are the identifiers the original's browser tests use (`frontend/e2e/*.spec.ts`); the rewrite should give the same controls stable identifiers of its own (for example JavaFX `id`s with the same names) so the same test flows can be written.
- Quoted texts are the original's. `N`, `X`, `<label>` and the like stand for values filled in at run time; `(s)` marks a plural the original forms properly.
- Only what the code does is listed. Things in the original that look unfinished or inconsistent are collected in section 8 and are not acceptance items.

Contents:

1. Application shell
2. Screens (Truck section 2.1–2.7, pallet sections 2.8–2.14)
3. 3D viewer
4. Backend API
5. Data and files
6. Rules and calculations visible to the user
7. Build and distribution of the original
8. Inconsistencies found in the original


## 1. Application shell

### 1.1 Window and start-up

- [ ] One native window, created 1440 x 900, minimum size 1180 x 700, started maximized, background `#f6f7f8`, text in the window can be selected (`src/wcapp/app.py:113-116`).
- [ ] Native window title `WarehouseCubeApp` (`app.py:26, 114`).
- [ ] Document title `<project name> – WarehouseCube`, prefixed with `● ` while there are unsaved changes (`frontend/src/components/TopBar.tsx:107-109`); initial title `WarehouseCube` (`frontend/index.html:8`).
- [ ] Application icon: an isometric cube in blues (`#1c64d0`, `#12438f`, `#5b9bf0`) with a yellow (`#ffd400`) top face (`TopBar.tsx:17-27` `LogoMark`, `frontend/index.html:5`, `packaging/icon.ico`).
- [ ] Downloads are disabled in the window and external links open in the default browser (`app.py:111-112`).
- [ ] Start-up check (original only): when the WebView2 runtime is missing a native message box explains it and the program exits with code 2 (`app.py:56-73, 337-342`). Text: `WarehouseCubeApp needs the Microsoft Edge WebView2 Runtime, which is not installed on this computer. ...`
- [ ] A start-up failure writes `--- start-up` plus the stack trace to `errors.log` and shows `WarehouseCubeApp could not start.\n\n<error>`; exit code 1 (`app.py:343-354`).
- [ ] Missing interface files: `The interface files are missing (ui/index.html). Build the frontend first: cd frontend && npm run build` (`app.py:37-43`).
- [ ] Boot screen (`data-testid="boot-screen"`): spinner with `Starting WarehouseCube…` until `bootstrap` answers (`frontend/src/App.tsx:127-140`).
- [ ] Boot failure: red callout titled `WarehouseCube could not start` (`data-testid="boot-error"`) with the error text and a `Try again` button that repeats the start (`App.tsx:130-134`).
- [ ] On start the interface applies the stored theme, viewer options and panel states, creates an empty project named `Untitled load` in the preferred units, and opens `bootstrap.startup_project` when one was given (`frontend/src/store.ts:208-233`, `frontend/src/lib/project.ts:27-36`).
- [ ] The backend bridge is awaited for up to 3 s (polled every 50 ms) before the interface assumes it runs in a browser (`frontend/src/api.ts:33-59`).
- [ ] Bridge failures: `The application did not answer (<method>): <reason>`; `The application backend cannot be reached.`; `The backend gave no usable answer (<method>...)`; a failure without text: `Something went wrong.` (`api.ts:65-95`).

### 1.2 Command line and file association

- [ ] `WarehouseCubeApp.exe` starts the application (`app.py:8-12, 328-354`).
- [ ] `WarehouseCubeApp.exe <file>`: when the first argument does not start with `-` and is an existing file, its resolved path becomes `startup_project` and is opened after start (`app.py:334-336`, `store.ts:227`).
- [ ] `WarehouseCubeApp.exe --self-test OUT.json`: backend end-to-end test without a window (section 7.4) (`app.py:331-332`).
- [ ] `WarehouseCubeApp.exe --window-test OUT.json`: opens the window, checks the interface, closes (section 7.5) (`app.py:333`).
- [ ] Environment variables: `WAREHOUSECUBE_DATA_DIR` overrides the data folder (`storage.py:64-72`); `WAREHOUSECUBE_WEBVIEW_DIR` overrides the browser profile folder (`app.py:108-110`).
- [ ] `.warehousecube` files open with the application when the installer task was chosen (`packaging/installer.iss:57-61`).

### 1.3 Layout and navigation

- [ ] Vertical layout: top bar (48 px high), section navigation (40 px), then the page of the current section filling the rest (`App.tsx:142-159`; root `data-testid="app"`).
- [ ] Seven sections, in this order, each a tab button `data-testid="section-<key>"` with a tooltip (`store.ts:55-64`, `frontend/src/components/SectionNav.tsx`):
  - [ ] `truck` — **Truck** — "The truck, the freight list and box-by-box plans"
  - [ ] `freight` — **Freight** — "What is packed and what is still in packing"
  - [ ] `pallets` — **Pallets** — "Pallet labels, their contents and their arrangement"
  - [ ] `consolidation` — **Consolidation** — "Combine partial pallets"
  - [ ] `planner` — **Load Planner** — "Plan the trailer from pallets"
  - [ ] `loading` — **Loading Mode** — "Load pallet by pallet and confirm each one"
  - [ ] `results` — **Results** — "Pallet and trailer figures"
- [ ] The current section is underlined in the primary colour and marked `aria-current="page"`; the navigation has `data-testid="section-nav"` (`SectionNav.tsx:19-30`).
- [ ] Badges on section tabs (`SectionNav.tsx:12-17`): Pallets shows the number of pallets when above 0; Consolidation shows the number of consolidations with status proposed or approved; Load Planner shows `new plan` when a pending plan exists, else `review` when the approved plan needs review (these two badges in the warning colour).
- [ ] Leaving the Truck section for any other asks the backend for the warehouse state (`wh_state`) (`store.ts:874-878`).
- [ ] The application starts in the Truck section (`store.ts:126`).
- [ ] Truck section page (`data-testid="section-truck-page"`): left panel, a 28 px rail, the centre panel, a 28 px rail, the results panel (`App.tsx:146-153`).
- [ ] Rail buttons `data-testid="toggle-left-panel"` / `toggle-right-panel` collapse and expand the side panels; labels `Hide the truck and freight panel` / `Show the truck and freight panel` / `Hide the results panel` / `Show the results panel`; a collapsed rail shows the vertical text `Truck and freight` or `Results` (`App.tsx:91-107`).

### 1.4 Top bar (`frontend/src/components/TopBar.tsx`, `data-testid="top-bar"`)

- [ ] Logo mark and the word mark `WarehouseCube` ("Cube" in the primary colour; hidden on narrow windows) (`TopBar.tsx:113-116`).
- [ ] Project name field `data-testid="project-name"`, tooltip `Project name (click to rename)`: commits on blur or Enter, Escape restores; an empty name becomes `Untitled load` (`TopBar.tsx:29-51`).
- [ ] Unsaved indicator `data-testid="unsaved-indicator"` with attribute `data-dirty`: `● Unsaved changes` when dirty, `Saved` when clean and the project has a file, otherwise empty; tooltip is the file path or `Not saved to a file yet` (`TopBar.tsx:119-122`).
- [ ] Busy indicator: spinner with the busy text (`Opening…`, `Saving…`, `Exporting…`, `Preparing the printout…`, `Writing the workbook…`) (`TopBar.tsx:123`, `store.ts:676, 727, 774, 801, 1085, 1098`).
- [ ] `New` button `data-testid="new-button"`, tooltip `Start a new, empty project` (`TopBar.tsx:126-133`, `store.ts:650-655`): refused with the toast `Cancel the running optimization first.` while an optimization runs; asks to discard unsaved changes; keeps the current display units.
- [ ] `Open` button `data-testid="open-button"`, tooltip `Open a project file (Ctrl+O)`: native Open dialog with filters `WarehouseCube project (*.warehousecube)` and `All files (*.*)` (`TopBar.tsx:135-142`, `store.ts:667-683`, `api.py:303-311`).
- [ ] Recent projects menu `data-testid="recent-button"` / `recent-menu` (`TopBar.tsx:143-167`): heading `Recent projects`; empty text `No project has been saved yet.`; each entry (`data-testid="recent-item"`) shows the name, the path (or `File not found: <path>`, disabled) and the saved date (short month, day, hour, minute); an `x` button (`Remove <name> from the list`) removes the entry without opening it.
- [ ] `Save` button `data-testid="save-button"`, tooltip `Save the project (Ctrl+S)`; drawn as the primary button while there are unsaved changes (`TopBar.tsx:169-176`).
- [ ] `Save As` button `data-testid="save-as-button"`, tooltip `Save under another name (Ctrl+Shift+S)` (`TopBar.tsx:177-184`).
- [ ] Units button `data-testid="units-button"` showing `<length> · <weight>` opens a popover (section 1.8) (`TopBar.tsx:53-96`).
- [ ] Theme toggle `data-testid="theme-toggle"`: switches light/dark; tooltip `Light theme` / `Dark theme` followed by ` · version <app version>` (`TopBar.tsx:187-197`).
- [ ] There is no menu bar; all commands are buttons, popovers and drop-down menus.

### 1.5 Keyboard shortcuts (`frontend/src/App.tsx:31-58`)

- [ ] `Ctrl+S` (or Cmd+S): save the project; ignored while a confirmation dialog is open.
- [ ] `Ctrl+Shift+S`: save as.
- [ ] `Ctrl+O`: open a project; ignored while a confirmation dialog is open.
- [ ] The following work only in the Truck section with no dialog or confirmation open, and not while typing in an input, text area, select or editable element:
  - [ ] Adjust mode: `Ctrl+Z` undo; `Ctrl+Y` or `Ctrl+Shift+Z` redo.
  - [ ] Instructions mode (plan has at least one step): `Right` or `Down` next step; `Left` or `Up` previous step; `Home` first step; `End` last step (each stops playback); `Space` toggles playback unless a button has the focus.
- [ ] Project name field: `Enter` commits, `Escape` cancels (`TopBar.tsx:44`).
- [ ] Further keys handled inside individual screens are listed with those screens (section 2).

### 1.6 Unsaved changes, new, open, save

- [ ] Every change of the project sets the dirty flag; the flag is sent to the backend with `set_dirty` whenever it changes (`store.ts:315-326, 855-867`).
- [ ] Closing the window with unsaved changes shows a native Yes/No warning box titled `WarehouseCubeApp`: `This load has changes that are not saved.\n\nClose without saving?`; only Yes closes (`app.py:94-101`).
- [ ] New / Open with unsaved changes asks (`store.ts:636-639`): title `Discard unsaved changes?`, text `This project has changes that are not saved. Starting a new project discards them.` or `... Opening another project discards them.`, button `Discard changes` (destructive).
- [ ] New and Open are refused while an optimization runs: toast `Cancel the running optimization first.` (`store.ts:651, 668, 686`).
- [ ] Opening: toast `Opened "<name>"`, then one information toast per notice from the backend; the view is reset (no selection, View mode, checks re-run); the first plan becomes the active plan (`store.ts:657-664`).
- [ ] Save writes to the known path without asking; Save As (or a project without a path) shows the native Save dialog with the suggested name `<project name>.warehousecube`; toast `Project saved` with the path; the recent list is updated (`store.ts:723-740`, `api.py:288-295`).
- [ ] Saving, exporting or printing while a plan is invalid asks (`store.ts:712-721`): title `This plan is INVALID`, text `A plan in this project did not pass the checks and must not be used for loading. Save anyway? It stays marked as invalid.` (`N plans` for several; `Export` / `Print` in place of `Save`), button `Save anyway` / `Export anyway` / `Print anyway` (destructive).
- [ ] After saving, the project stays dirty only if it changed while the save was in progress (`store.ts:731`).

### 1.7 Dialogs, confirmations and toasts

- [ ] One shared confirmation dialog (`data-testid="confirm-dialog"`) with a title, optional description, `Cancel` (`data-testid="confirm-cancel"`) and a confirm button (`data-testid="confirm-ok"`, default text `Confirm`, red when destructive); closing it any other way counts as Cancel (`frontend/src/components/common.tsx:157-177`, `store.ts:236-243`).
- [ ] Toasts appear bottom-centre, with a close button, coloured by kind (success, info, warning, error) with an icon, following the theme (`frontend/src/main.tsx:12`, `frontend/src/components/ui/sonner.tsx`).
- [ ] Saved-file toast: `<What> saved` with the path as description, where What is `Project`, `PDF report`, `Excel report`, `CSV assignment`, `Image`, `Template`, `Pallet workbook` (`store.ts:629-634, 780-786, 831, 1099`).
- [ ] Backend error texts are shown as they are in an error toast (`store.ts`, every `toast.error(errorText(e))`).
- [ ] Tooltips appear after 300 ms (`main.tsx:10`).
- [ ] Status is never colour alone: pills and callouts carry an icon and words; tones neutral, info, success, warning, danger (`common.tsx:14-46`).
- [ ] Meters: a horizontal bar for a ratio clamped to 0..1 (`common.tsx:48-62`).

### 1.8 Units

- [ ] Display units belong to the project and are stored as the preference for new projects: length `in`, `ft`, `cm`, `m`, `mm`; weight `lb`, `kg` (`frontend/src/lib/units.ts:12-22`, `store.ts:198-204`).
- [ ] Units popover (`TopBar.tsx:66-93`): heading `Units`, text `How sizes and weights are shown and typed. Switching never changes the data.`; two system buttons `Imperial in · lb` (`data-testid="units-imperial"`) and `Metric cm · kg` (`units-metric`); a `Length` select (`units-length`: Inches (in), Feet (ft), Centimeters (cm), Meters (m), Millimeters (mm)) and a `Weight` select (`units-weight`: Pounds (lb), Kilograms (kg)).
- [ ] Changing units marks the project as changed but never rewrites stored values (`store.ts:199-204`, `units.ts:1-7`).
- [ ] Conversion factors: in 2.54 cm, ft 30.48 cm, m 100 cm, mm 0.1 cm, lb 0.45359237 kg (`units.ts:24-27`).
- [ ] Input fields show a stored value exactly when it is a short decimal (up to 6 places) in the display unit, otherwise to 3 decimals; a value is stored again only when the typed text really changed (`units.ts:46-65`, `common.tsx:89-155`).
- [ ] Typed numbers accept a decimal comma or point, surrounding spaces and thousands separators (`1,5`, `1.5`, `1.234,5`, `1,234.5`) (`units.ts:67-80`).
- [ ] Unit field validation messages: `Required`, `Not a number`, `Whole number`, `Cannot be negative`, `At least <min>`, `Must be greater than 0` (`common.tsx:130-144`).
- [ ] Reading formats (`units.ts:82-130`): lengths with 1 (in), 2 (ft), 1 (cm), 2 (m), 0 (mm) decimals; weights with 0 (lb) or 1 (kg) decimals; thousands separators; missing values as `–`; sizes as `L × W × H unit` or `size not known`.
- [ ] Volumes: cubic feet (`ft³`, 1 ft³ = 0.028316846592 m³) with in/ft, cubic metres (`m³`) otherwise; 0 decimals from 100, else 1 (`units.ts:109-121`).
- [ ] Floor loading: `lb/ft²` with pounds, `kg/m²` with kilograms (1 ft² = 0.09290304 m²) (`units.ts:123-130`).
- [ ] Other formats (`frontend/src/lib/format.ts`): percentages (`–` when unknown), counts with thousands separators, plural words, durations `4.2 s` / `12 s` / `1 min 12 s`, turn labels (`As entered`, `Quarter turn on the floor`, `Laid on its side`, `Stood on its end`), rotation labels (`Any way`, `This side up`, `Do not turn`).
- [ ] Loading-step texts come from the backend in centimetres and inches; for ft, m and mm the same sentences are built in the interface from the coordinates (`frontend/src/lib/instructions.ts`).

### 1.9 Theme, colours, fonts

- [ ] Light and dark themes, switched with the top-bar toggle and stored in the preferences; a stored value `system` follows the operating system (`store.ts:151-185`, `storage.py:111-112`).
- [ ] Font: Geist Variable (fallback system-ui, Segoe UI); monospace: Cascadia Mono / Consolas; tabular digits in number columns (`frontend/src/index.css:10-11, 212-214`).
- [ ] Light palette (`index.css:72-126`): background `#f6f7f8`, text `#16181c`, cards `#ffffff`, primary `#1c64d0`, secondary/accent `#eceef1`, muted `#f0f1f3`, muted text `#5a6069`, border `#e1e3e7`, input border `#cdd1d7`, focus ring `#5b9bf0`, destructive `#c8302f`, success `#16a34a` / `#15803d`, warning `#f2a90f` / `#7a4f00`, danger `#dc2626` / `#b3261e`, info `#257de0`, highlight `#ffd400` on `#1f1a00`, corner radius 6 px.
- [ ] Dark palette (`index.css:129-181`): background `#121315`, text `#e8e9ec`, cards `#18191c`, popovers `#1e2024`, primary `#2f7de6`, secondary `#222428`, muted `#1e2023`, muted text `#9a9fa8`, border `#26282d`, input `#33363c`, ring `#3d8df2`, destructive `#eb6263`, success `#3fae6f` / `#4cc38a`, warning `#f2a90f` / `#f2b53a`, danger `#e5484d` / `#f0807f`, info `#338ced`.
- [ ] Thin scrollbars; pointer cursor on enabled buttons (`index.css:199-207`).
- [ ] Printing hides elements marked `no-print` and uses a white page (`index.css:225-232`).

### 1.10 Drag and drop of files

- [ ] Dragging a file over the window shows a full-window overlay (`data-testid="drop-overlay"`): `Drop the file to import it` and `.xlsx · .xls · .csv · .warehousecube` (`App.tsx:60-89, 165-172`).
- [ ] Dropping takes the first file (`store.ts:837-846`): `.warehousecube` opens it as a project (after the discard question); `.xlsx`, `.xls`, `.csv` open the Import dialog with it (refused with `Cancel the running optimization first.` while optimizing); anything else: error toast `"<name>" is not a file this application reads.` with the description `Freight: .xlsx, .xls or .csv. Project: .warehousecube.`
- [ ] The file chooser of the Import button accepts `.xlsx, .xls, .csv, .warehousecube` and treats the chosen file the same way (`store.ts:850-853`).

### 1.11 Preferences written by the interface

- [ ] 400 ms after a change of units, theme, viewer options or panel state, `set_prefs` is called with `{units, theme, viewer, panels:{left,right}}` (`store.ts:170-197`).

### 1.12 Checks that follow every change (Truck section)

- [ ] 250 ms after a change of freight, truck or settings the interface asks `check_lines`, `check_truck` and `input_hash`; late answers of an older request are dropped (`store.ts:245-308`).
- [ ] A change of trucks, freight or settings marks existing plans as outdated at once; the mark is cleared when the backend's hash equals every plan's `input_hash` (`store.ts:310-326`, `lib/project.ts:92-103`).
- [ ] A change of trucks, freight or settings while in Adjust mode leaves Adjust mode (`store.ts:323`).


## 2. Screens

### 2.1 Truck section: left panel (`frontend/src/components/LeftPanel.tsx`, `data-testid="left-panel"`)

A 320 px wide column with three numbered steps (scrolling) and the optimize action fixed at its foot. Each step heading shows its number in a blue circle, replaced by a green check mark when the step is done (`LeftPanel.tsx:23-36`).

#### Step 1 "Truck" (`data-testid="step-truck"`; done when at least one truck exists and it has no problems) (`LeftPanel.tsx:82-133`)

- [ ] Empty state: text `Choose the truck or trailer you are loading.` and a large `Add truck` button (`data-testid="add-truck"`) that opens the Add truck dialog.
- [ ] Truck list (`data-testid="truck-list"`), one row per truck (`data-testid="truck-row"`, attribute `data-active`): a radio mark, the name, and in multi-truck planning its position `#n`; clicking selects the truck (tooltip `Use this truck`, or `Show this truck` in multi-truck planning) (`LeftPanel.tsx:39-80`).
- [ ] Row menu (`data-testid="truck-menu"`, label `Actions for <name>`):
  - [ ] `Edit dimensions…` (`truck-edit`) opens the truck editor.
  - [ ] `Rename` (`truck-rename`) turns the name into a text field (`truck-rename-input`); Enter or leaving commits, Escape cancels; an empty name or a name another truck has is ignored.
  - [ ] `Duplicate` (`truck-duplicate`) adds a copy with a unique name (`<name> 2`, `<name> 3`, ...; `lib/project.ts:61-70`) and selects it.
  - [ ] `Load earlier` / `Load later` (only with more than one truck; disabled at the ends) change the order in which trucks are filled.
  - [ ] `Remove` (`truck-remove`, red) removes the truck at once (no confirmation); if it was selected the first remaining truck is selected; if it was the automatic truck type that choice is cleared (`store.ts:341-350`).
- [ ] `Add truck` button (outline) below the list.
- [ ] Summary of the selected truck (`data-testid="truck-summary"`): `Inside L × W × H` (`truck-dims`), `Payload` (weight or `not limited`), `Door W × H` (the inside size when no door size is set), `Usable volume` (when known), `Built in` (`N structure(s)`, when any).
- [ ] `Verified dimensions` switch (`data-testid="verified-toggle"`).
- [ ] While not verified, a warning line (`data-testid="unverified-notice"`): `Typical preset dimensions — verify against your equipment` for a truck made from a preset, otherwise `Dimensions not verified — measure your equipment and confirm` (`LeftPanel.tsx:116-120`, `TruckDialogs.tsx:17`).
- [ ] `Edit truck` button (`data-testid="edit-truck"`).
- [ ] Truck problems: red callout `This truck cannot be used yet` with the list of messages (`data-testid="truck-problems-panel"`).

#### Step 2 "Freight" (`data-testid="step-freight"`; done when there is freight and no record has an error) (`LeftPanel.tsx:137-186`)

- [ ] Import button (`data-testid="import-button"`): `Import Excel` (primary) when there is no freight, `Import another Excel file` (outline) otherwise; opens a file chooser.
- [ ] Hint `or drop an .xlsx, .xls or .csv file anywhere in this window`.
- [ ] `Download template:` with links `Excel` (`data-testid="template-xlsx"`) and `CSV` (`template-csv`); the imperial template with in/ft display units, the metric one otherwise (`store.ts:828-835`).
- [ ] Freight summary (`data-testid="freight-summary"`), shown when there is freight: the imported file name and sheet; `Records` (`freight-records`), `Units` (`freight-units`), `Volume`, `Known weight` (`unknown` when no record has a weight), `Weight unknown` (`N record(s)`, when any).
- [ ] Attention pill (`data-testid="freight-attention"`): `N record(s) need(s) attention`, red when a record has an error, plus `N record(s) with an error cannot be planned.`
- [ ] Button (`data-testid="view-freight"`): `View / edit freight`, or `Enter freight by hand` when there is none; opens the Freight table dialog.

#### Step 3 "Optimize" (`data-testid="step-optimize"`; done when plans exist and are not outdated) (`LeftPanel.tsx:266-335`)

- [ ] Mode radio cards, one per search mode from `bootstrap.modes` (`data-testid="mode-quick"`, `mode-balanced`, `mode-max_cube`): label, `target N s` (tooltip `A target, not a guarantee: the first loading strategy always runs to the end`) and description; disabled while a job runs.
- [ ] Two-way switch `One truck` (`data-testid="planning-single"`) / `Several trucks` (`planning-multi`); disabled while a job runs. Choosing several trucks presets the automatic truck type to the first truck when none is chosen.
- [ ] Multi-truck options (`data-testid="multi-options"`): text `The trucks of step 1 are filled in the order listed, each with what the earlier ones left.`; switch `Add trucks automatically until everything is loaded` (`auto-allocate`); when on: select `Truck type to add` (`auto-truck`, with `Choose…` when the stored choice no longer exists) and whole-number field `Max trucks` (`max-trucks`, at least 1, required).
- [ ] `Advanced settings` toggle (`data-testid="advanced-toggle"`), collapsed by default; panel `data-testid="advanced-settings"` (`LeftPanel.tsx:235-264`):
  - [ ] `Time limit per truck (seconds)` (`time-limit`, at least 1; placeholder `<mode default> (<mode label>)`).
  - [ ] `Objective` select (`objective`) from `bootstrap.objectives`, with the objective's description as hint.
  - [ ] `Minimum support under each unit: N%` slider (`min-support`), 50 to 100 in steps of 5; hint `Share of a unit's base that must rest on something.`
  - [ ] Switch `Support must be under the middle`.
  - [ ] Switch `Every unit needs a clear path from the doors` (`enforce-access`).
  - [ ] `Reach limit over freight` (length, at least 0, placeholder `not limited`; hint `How far a loader reaches over freight that is already in.`).
  - [ ] `Weight guard (times heavier than what is below)` (at least 1, placeholder `off`; hint `A unit weighs at most this many times each unit it rests on. Empty: off.`).
  - [ ] Switch `Keep orders together` (`keep-orders`).
  - [ ] Switch `Load in delivery stop order` (`stop-order`).
  - [ ] `Stacking rules by category` (`LeftPanel.tsx:189-233`): without categories and rules the text `The freight has no categories. Fill the Category column to use these rules.`; otherwise one card per rule (`data-testid="stack-rule"`) with a select for the category on top, a select `must not stand on` / `may stand on`, a select for the category below (each offering `Any category` plus the categories in the freight, sorted), and a remove button; `Add rule` (`add-stack-rule`) adds "second category must not stand on first category".

#### Optimize action (`data-testid="optimize-action"`) (`LeftPanel.tsx:338-391`)

- [ ] Without pallets: primary button `Optimize Load` (`data-testid="optimize-button"`), disabled while something blocks it, with the reason below (`optimize-blocker`).
- [ ] Blocker texts, first that applies (`store.ts:500-512`): `Wait for the pallet planning to finish, or cancel it.`; `Add a truck first (step 1).`; `Import or enter freight first (step 2).`; `The truck has a problem: fix it in step 1.`; `N freight record(s) has/have an error: fix or remove it/them in the freight table.`; `Choose which truck type to add automatically.`
- [ ] With at least one pallet that has contents: primary button `Plan the Load by Pallet` (`data-testid="plan-by-pallet"`, disabled without a truck) that switches to the Load Planner and starts a pallet loading plan; hint (`pallet-plan-hint`) `N pallet(s) in this project. The plan uses them, approved consolidations and freight that is on no pallet.`; and a small button `Plan box by box instead (ignores the pallets)` (`optimize-button`) with the same blocker rules.
- [ ] While a job runs (`data-testid="job-progress"`): `Optimizing…` (or `Stopping…`), the percentage (`job-percent`), a progress bar, the stage text (`job-stage`, `Starting…` at first), `Best so far: X% cube, N of M units` with ` (truck K)` from the second truck (`job-best`), and `Cancel` (`cancel-button`, disabled while stopping or before the job has an id).
- [ ] The job is polled 200 ms after the start and then every 350 ms (`store.ts:479-498`).
- [ ] Failure (`data-testid="job-error"`): red callout `The optimization did not finish` with the message; fallbacks `The optimization failed.` and `No plan could be made.` (`store.ts:447-459`).
- [ ] On success the new plans replace the old ones, the first is shown in View mode, the outdated mark is cleared and the finish message is kept for the results panel (`store.ts:438-445, 460-476`).
- [ ] Cancelled: information toast with the backend message (fallbacks `Optimization cancelled. No plan was found before it stopped.` / `Optimization cancelled. Showing the best plan found before it stopped.`).

### 2.2 Add truck dialog (`frontend/src/components/TruckDialogs.tsx:43-91`, `data-testid="add-truck-dialog"`)

- [ ] Title `Add a truck`; text `Pick the equipment you are loading. Every value can be changed afterwards.`
- [ ] Section `Your saved trucks` (only when there are any): one card per saved truck (`data-testid="saved-truck-<key>"`) with a delete button (`Delete saved truck <label>`, deletes at once); note `Verified dimensions` when it was saved as verified.
- [ ] Section `Standard equipment` with the warning `Typical preset dimensions — verify against your equipment. Real trailers differ by make, year and options.` and one card per preset (`data-testid="preset-<key>"`).
- [ ] Each card shows the label, the inside size, `Payload <weight>` or `Payload not set`, and the preset's note (two lines at most).
- [ ] Presets, in this order (`storage.py:37-43`, values in `website_presets.py:38-55`): `dry_van_53` 53 ft dry van; `dry_van_48` 48 ft dry van; `pup_28` 28 ft pup trailer; `straight_truck_26` 26 ft box truck; `reefer_53` 53 ft refrigerated trailer; `box_truck_16` 16 ft box truck; `cargo_van` Cargo van; `container_20` 20 ft shipping container; `container_40` 40 ft shipping container; `container_40hc` 40 ft high-cube container; `eu_semi_136` 13.6 m European semi-trailer.
- [ ] Picking a card adds a truck named after it (made unique), not verified for presets, selects it and closes the dialog.
- [ ] `Custom truck: enter my own dimensions` (`data-testid="custom-truck"`) opens the editor for a new truck; `Cancel`.

### 2.3 Truck editor dialog (`TruckDialogs.tsx:154-280`, `data-testid="truck-editor"`)

- [ ] Title `Custom truck` (new) or `Edit <name>`; text `Inside dimensions of the loading space, in <length unit> and <weight unit>.`
- [ ] `Name` (`data-testid="truck-name"`): errors `Give the truck a name`, `Another truck already has this name`. A new truck starts as `Custom truck`.
- [ ] Switch `Verified dimensions (measured on this equipment)` (`truck-verified`); while off for a preset truck, the warning `Typical preset dimensions — verify against your equipment.`
- [ ] Section `Loading space`: `Inside length` (`truck-length`), `Inside width` (`truck-width`), `Inside height` (`truck-height`) (required, above 0); `Maximum payload` (`truck-payload`, placeholder `not limited`); `Door opening width`, `Door opening height` (placeholder `as the inside`); `Keep free under the roof`; `Keep free at the doors`.
- [ ] Section `Axles and supports` (`Optional. Used to estimate how the weight is shared between the front and the rear.`): `Front support (kingpin / front axle) from front wall`, `Rear axle group from front wall` (placeholder `not set`), `Number of axles` (whole number), `Maximum weight on the front support`, `Maximum weight on the rear axles`, `Floor load limit` (lb/ft² or kg/m²) (placeholder `not limited`).
- [ ] Section `Built into the body` (`Freight is never placed inside these.`): structures editor (`TruckDialogs.tsx:99-151`).
  - [ ] Empty text `Nothing is built into the body. Add wheel wells, a refrigeration unit or an area to keep clear if this truck has them.`
  - [ ] One `Add` button per kind (`data-testid="add-structure-<kind>"`): Wheel well, Refrigeration unit, Support beam, Shelf, Raised floor, Other obstruction, Area to keep clear (labels from `bootstrap.structure_kinds`; notes and defaults in `frontend/src/lib/structures.ts:14-22`).
  - [ ] Each structure (`data-testid="structure-row"`): `Kind` select (changing it sets "bears load" and "part of the floor" to the kind's defaults), `Name (optional)`, remove button, the kind's note, `From front wall`, `From left wall`, `Above floor`, `Length`, `Width`, `Height`.
  - [ ] Except for "Area to keep clear": switch `Freight may stand on it`; when on, `It carries at most` (weight, placeholder `not limited`) and switch `It is part of the floor`.
  - [ ] Kind defaults: wheel well bears load; shelf bears load; raised floor bears load and is floor; the others bear nothing.
- [ ] `Note` text area.
- [ ] The draft is sent to `check_truck` 300 ms after each change; problems are shown under their fields and in a red callout `This truck cannot be used yet` (`data-testid="truck-problems"`); the usable volume is shown in the footer (`Usable volume N ft³` / `N.N m³`).
- [ ] `Save for future use` (`data-testid="save-custom-truck"`) stores the truck under its name; toast `"<name>" saved for future use.` (`store.ts:364-372`).
- [ ] `Cancel`; `Add truck` / `Save changes` (`data-testid="truck-save"`). Both save buttons are disabled until the check has answered without problems and the name is valid.

### 2.4 Freight table dialog (`frontend/src/components/FreightTable.tsx`, `data-testid="freight-dialog"`)

- [ ] Title `Freight`; summary line (`data-testid="freight-table-summary"`): `N records · N units · volume · known weight <weight or unknown>` plus ` · N record(s) without weight`; then `Sizes in <unit>, weights in <unit>. Click a cell to change it.`
- [ ] Search field (`data-testid="freight-search"`, placeholder `Search SKU, description, order…`): matches SKU, name, description, destination, order number and category, ignoring case.
- [ ] Filter select (`data-testid="freight-filter"`): `All freight`, `Needs attention`, `Has an error`, `Missing weight`, `Not stackable`, `Fragile`, `Floor only`.
- [ ] Attention pill `N record(s) need(s) attention`; clicking it sets the filter to "Needs attention".
- [ ] `N of M shown` (`data-testid="freight-shown"`) when rows are filtered out.
- [ ] `Add row` (`freight-add`): appends an empty record (quantity 1, type carton, rotation any, stackable), clears search, filter and sorting, scrolls to it and focuses its SKU cell.
- [ ] `Import another file` (`freight-import`).
- [ ] `Clear all` (`freight-clear`, disabled without freight): asks `Remove all freight?` / `N record(s) will be removed from this project.` (+ ` The plan will be outdated.` when plans exist) / `Remove all` (destructive).
- [ ] Table (`data-testid="freight-table"`): only the visible rows are created (row height 32 px, 10 rows of overscan); sticky header; horizontal scrolling.
- [ ] Columns, in order (`FreightTable.tsx:30-50`), each header a sort button `data-testid="sort-<key>"` (ascending, descending, off; unknown values always last; numeric-aware text order); length and weight headers carry the unit:
  - [ ] status icon column (error or attention icon; tooltip lists the record's messages)
  - [ ] `sku` SKU (text)
  - [ ] `name` Description (text)
  - [ ] `quantity` Qty (whole number, at least 1)
  - [ ] `length_cm` Length, `width_cm` Width, `height_cm` Height (above 0)
  - [ ] `weight_kg` Weight (may be empty: placeholder `unknown`; 0 is refused with `Enter a weight above 0, or leave it empty when it is not known`)
  - [ ] `freight_type` Type (select: Carton, Pallet, Crate, Long item, Appliance, Furniture, Irregular (bounding box))
  - [ ] `rotation` Rotation (select: Any way, This side up, Do not turn)
  - [ ] `stackable` Stackable (check box; tooltip `Off: nothing is placed on it`)
  - [ ] `floor_only` Floor only (check box)
  - [ ] `fragile` Fragile (check box)
  - [ ] `max_stack` Max stack (whole number from 1, or empty: `no limit`)
  - [ ] `max_load_kg` Max load (weight, or empty: `no limit`)
  - [ ] `priority` Priority (whole number)
  - [ ] `delivery_stop` Stop (whole number from 1, or empty: `–`)
  - [ ] `destination` Destination, `order_number` Order, `category` Category (text)
  - [ ] remove button (`data-testid="freight-remove"`, removes the record at once)
- [ ] Rows have `data-testid="freight-row"` and `data-line="<id>"`; rows with an error are tinted red; cells with a problem show it as a tooltip and a red border.
- [ ] Cells commit on leaving or Enter; Escape restores; an invalid entry is marked (`Not a valid value`) and not stored; emptying a field that cannot be empty restores it.
- [ ] Empty states (`data-testid="freight-empty"`): `No freight yet. Import an Excel file, or add rows by hand.` / `No record matches the search or the filter.`
- [ ] Footer note when plans exist: `Changing the freight makes the current plan outdated: optimize again afterwards.`
- [ ] Not editable in this table (set only by import): description, allowed "up" sides, maximum stacking height, handling text, order line, quantity packed.

### 2.5 Import dialog (`frontend/src/components/ImportDialog.tsx`, `data-testid="import-dialog"`)

- [ ] Opens for a chosen or dropped `.xlsx`, `.xls` or `.csv` file; clicking outside does not close it; size 92% of the window height, up to 1280 px wide.
- [ ] While reading: title `Import freight`, the file name, `Reading <name>…`; failure: red callout `This file could not be read` (`data-testid="import-error"`) with the message and a `Close` button.
- [ ] `Sheet` select (`data-testid="import-sheet"`), only when the workbook has more than one sheet; changing it resets the column matching and the corrections.
- [ ] `Unit of the size columns` select (`import-length-unit`): placeholder `Choose the unit of the size columns` while not chosen (highlighted); options Inches (in), Feet (ft), Centimeters (cm), Millimeters (mm), Meters (m).
- [ ] `Unit of the weight column` select (`import-weight-unit`): placeholder `Choose the unit of the weight column` (highlighted when a weight column is matched) or `No weight column`; options Pounds (lb), Kilograms (kg).
- [ ] Notes: `Size unit read from a column header.`, `Size unit read from the size cells.`, `Weight unit read from a column header.`; when a unit is missing (`data-testid="import-needs-unit"`): `The file does not say its units. They are never guessed: choose them.`
- [ ] `Checking…` with a spinner while a preview is being recalculated; answers of superseded requests are dropped.
- [ ] Column matching panel (`data-testid="import-mapping"`), heading `Columns` / `Which column of the file holds what. Suggested from the headers.`: fields grouped by their group name; each field a select `data-testid="map-<field key>"` listing the file's columns, with `Choose a column…` (required fields, marked `*`) or `Not in the file`; missing required fields are shown in red. (Field list: section 5.5.)
- [ ] Summary bar when everything needed is chosen (`data-testid="import-summary"`): records, units, volume, `Known weight`, pills `N valid` (`import-valid`), `N with errors` (`import-invalid`), `N need attention`, `N without weight`, `N duplicates`.
- [ ] Otherwise a warning callout `Before the rows can be read` (`data-testid="import-needs"`) with one of: `Choose the unit of the size columns.`; `Choose the unit of the weight column.`; `Choose a column for: <field labels>.`
- [ ] Preview table (`data-testid="import-preview"`): columns `Row`, `Status`, up to 11 matched fields (plus fields that have an error somewhere), `What to check`; only visible rows are created (30 px rows, 12 overscan).
- [ ] Each row (`data-testid="import-row"`, attribute `data-status`): the spreadsheet row number; status `OK`, `Check`, `Error` or `Waiting`; the cell texts; errors and warnings joined with ` · `.
- [ ] A cell with an error is an input (`data-testid="import-fix"`, tooltip = the message); a changed text is sent as an override on leaving or Enter and the preview is recalculated.
- [ ] Empty states: `The rows appear here once the units and the required columns are chosen.` / `No row has a problem.` / `The file has no data rows.`
- [ ] Check box `Show only rows with problems` (`import-only-problems`).
- [ ] `Showing the first N rows. All rows are imported.` when the preview is truncated; up to 3 file-level issue messages.
- [ ] Footer, when the project already has freight: `Current freight (N record(s)):` with radio buttons `Replace` (`import-replace`) and `Add to it / update` (`import-append`); one must be chosen.
- [ ] Footer, when rows have errors: check box `Import valid rows only (N of M)` (`import-skip-invalid`).
- [ ] Reason the import is not possible (`data-testid="import-why"`): `No row can be imported yet.`; `N row(s) has/have errors: correct it/them below, or import the valid rows only.`; `Choose whether to replace the current freight or add to it.`
- [ ] `Cancel`; `Import N record(s)` (`data-testid="import-commit"`), enabled when units and required columns are chosen, at least one row is valid, invalid rows are either absent or skipped, and replace/add is chosen.
- [ ] Commit without packing or pallet data: replaces the freight or appends to it; toast `N record(s) imported (N unit(s))`, with `N row(s) with errors left out: 3, 9, …` (first 12 row numbers) as description (`ImportDialog.tsx:97-123`).
- [ ] Commit when the file has pallets or packed quantities, or the project already has pallets: the result goes through `wh_import` in mode `update` (add/update chosen and freight exists) or `replace`; the toast is the backend's message; up to 6 notes follow as information toasts.
- [ ] A commit error is shown in a red callout in the dialog, which stays open.


### 2.6 Truck section: centre panel (`frontend/src/components/CenterPanel.tsx`, `data-testid="center-panel"`)

- [ ] Plan tabs (`data-testid="plan-tabs"`), only with two or more plans: one tab per plan `Truck <load number>` with its cube utilization and a warning icon when invalid (`data-testid="plan-tab-<load number>"`, tooltip = truck name); selecting a tab shows that plan, clears the selection and leaves Adjust mode (`CenterPanel.tsx:27-45`, `store.ts:404-407`).
- [ ] Outdated banner (`data-testid="outdated-banner"`): `Freight or truck changed — re-optimize.` `The plan below was made for the earlier data and is outdated.` with the button `Optimize again` (`reoptimize-button`, disabled while blocked or running) (`CenterPanel.tsx:400-406`).
- [ ] While outdated the 3D view is dimmed and desaturated and carries the stamp `OUTDATED PLAN` (`data-testid="outdated-stamp"`); the free space at the doors is not shown (`CenterPanel.tsx:423-440`).
- [ ] Invalid banner (`data-testid="invalid-banner"`): `INVALID plan.` `It did not pass the checks and must not be used for loading. See the reasons under Results.` (`CenterPanel.tsx:407-412`).
- [ ] The 3D view shows the plan's truck (or the selected truck when there is no plan) whenever its three inside dimensions are above 0 (`CenterPanel.tsx:414-429`).
- [ ] No usable truck (`data-testid="no-truck"`): an empty canvas with the hint card.
- [ ] Hint card without a plan (`data-testid="empty-hint"`): heading `Plan a load in three steps` (no truck) or `This is your empty truck, drawn to scale.`; steps `1 Add a truck`, `2 Import your Excel freight list`, `3 Click Optimize Load` (finished steps struck through with a green number); an `Optimize Load` button when truck and freight exist and nothing blocks (`CenterPanel.tsx:333-360`).
- [ ] Bottom bar (`data-testid="bottom-bar"`, at most 46% of the height, only with a plan): a three-way switch `View` (`mode-view`), `Loading instructions` (`instructions-toggle`), `Adjust manually` (`adjust-toggle`), disabled while a job runs; on the right `<truck name> · N units loaded`, or in instructions mode the pill `Viewing instructions only · nothing is recorded as loaded` (`viewing-only`) (`CenterPanel.tsx:47-64, 442-454`).
- [ ] The unit inspector and the colour legend of the 3D view are shown in View mode only (`CenterPanel.tsx:424-425`).

#### View mode: sequence bar (`data-testid="sequence-bar"`, `CenterPanel.tsx:90-103`)

- [ ] Transport buttons (compact) and a slider (`sequence-slider`) from 1 to the number of loaded units; the view shows steps 1..N; text (`sequence-text`) `Loaded N of M` or `All M units loaded`.
- [ ] Moving the slider stops playback; at the right end everything is shown.

#### Transport (`CenterPanel.tsx:66-88`)

- [ ] `First step` (`instructions-first`, tooltip `First step (Home)`), `Previous step` (`instructions-prev`, `Previous step (←)`), Play/Pause (`instructions-play`, `Play (Space)` / `Pause (Space)`), `Next step` (`instructions-next`, `Next step (→)`), `Last step` (`instructions-last`, `Last step (End)`); first/previous disabled at step 1, next/last at the end.
- [ ] Playback speed select (`instructions-speed`): 0.5×, 1×, 2×, 4×, 10×; one more unit every 900 ms / speed (at least 40 ms); playback stops at the last step; starting playback at the end restarts from step 1 (`CenterPanel.tsx:383-393`, `store.ts:424-429`).

#### Loading instructions mode (`data-testid="instructions-panel"`, `CenterPanel.tsx:114-164`)

- [ ] Entering shows step 1 (or the step the slider was on); the current unit is drawn in yellow with a heavy frame.
- [ ] `Step N of M` (`instructions-step`), the transport, a `Print` button (`print-button`: prints the instructions of this plan) and a step slider (`instructions-slider`).
- [ ] Product line: a yellow swatch, the name (`instructions-product`: name, else SKU, else `Freight`), `unit K of Q`.
- [ ] Instruction text (`instructions-text`), three lines: `Load <name> (<SKU>, #<unit>).` / `Place it <where>, <front distance>, <side distance>.` / `It is L long x W wide x H high.` in the display unit (`frontend/src/lib/instructions.ts`).
- [ ] Notes (`instructions-notes`): the step's notes, the line's handling text, and `Earlier freight is in the way of this spot.` when access is blocked.
- [ ] Facts: `SKU` (`instructions-sku`), `Weight` (or `unknown`), `Size as placed (L × W × H)` (`instructions-dims`), `Orientation`.
- [ ] Empty: `This plan has no loaded units, so there is nothing to step through.`

#### Adjust mode (`data-testid="adjust-panel"`, `CenterPanel.tsx:166-330`)

- [ ] Heading `Manual adjustment` with a status pill (`adjust-status`): `Valid` or `INVALID · N violation(s)`; `Checking…` while a change is being checked.
- [ ] `Undo` (`adjust-undo`, tooltip `Undo (Ctrl+Z)`) and `Redo` (`adjust-redo`, `Redo (Ctrl+Y)`); history of up to 100 states (`frontend/src/lib/history.ts`).
- [ ] `Re-optimize the rest` (`adjust-reoptimize`): disabled without a locked unit (tooltip `Lock the units that must stay where they are first`), otherwise tooltip `Keeps the N locked unit(s) in place and plans everything else again`.
- [ ] Re-optimize with unlocked freight under a locked unit asks (`store.ts:588-616`): `Lock what the locked units stand on?` / `1 unit that is not locked carries a locked unit. To keep the locked units where they are, it has to stay too and will be locked.` (plural form for several) / `Lock it and continue` or `Lock them and continue`.
- [ ] The re-optimized plan replaces the adjusted plan, keeps its load number, and becomes one more step of the undo history (`store.ts:461-472`).
- [ ] Without a selected unit (`adjust-hint`): `Click a unit in the 3D view to move, turn, lock or remove it.` plus `N locked.`
- [ ] With a selected unit: its name (`adjust-selected`: `<SKU or name> #<unit>`), `step N`, a `Locked` pill.
- [ ] Coordinate fields `From front wall` (`adjust-x`), `From left wall` (`adjust-y`), `Above floor` (`adjust-z`) in the display unit; committed on leaving or Enter.
- [ ] Orientation select (`adjust-rotate`): the orientations the line allows (from `plan_orientations`), each as `L × W × H unit · <turn label>`; placeholder `Turn it…` / `Orientation`; disabled with fewer than two.
- [ ] `Lock position` / `Unlock` (`adjust-lock`).
- [ ] `Remove from plan` (`adjust-remove`): the unit moves to the not-loaded list (reason "manual").
- [ ] Move buttons: toward the front wall (`adjust-move-front`), toward the doors (`adjust-move-rear`), toward the left wall (`adjust-move-left`), toward the right wall (`adjust-move-right`), up (`adjust-move-up`), down (`adjust-move-down`); coordinates never go below 0.
- [ ] `Step` select (`adjust-step`): 1 in, 2 in, 6 in (default), 12 in with imperial lengths; 1 cm, 5 cm, 10 cm (default), 25 cm otherwise.
- [ ] Editing a unit is disabled while it is locked, while a check runs and while a job runs.
- [ ] `Lock all` (`adjust-lock-all`), `Unlock all` (`adjust-unlock-all`), `N of M locked`.
- [ ] Every change is sent to `plan_check`; the answer replaces the plan on screen and is added to the history; a refusal is shown in a red callout (`adjust-error`) (`store.ts:558-578`).
- [ ] Violations (`adjust-violations`): red callout `This arrangement breaks the loading rules` listing up to 50 (`Step N: <message>`), then `and N more`.
- [ ] Leaving Adjust mode keeps the adjusted plan; the plan is marked `edited`.

### 2.7 Truck section: results panel (`frontend/src/components/ResultsPanel.tsx`, `data-testid="results-panel"`, 344 px wide)

- [ ] Header `Results · Truck <load number>`; pill `Outdated` (`outdated-pill`) when outdated.
- [ ] Empty state (`data-testid="results-empty"`): `No plan yet` / `Add a truck, import the freight and click Optimize Load. The result appears here.` (or `The optimization is running…`).
- [ ] Outdated callout (`results-outdated`): `Freight or truck changed — re-optimize` / `These figures describe the earlier data, not what is on the left now.`; the figures are dimmed.
- [ ] Finish message of the last optimization (`job-message`), when not outdated.
- [ ] Summary (`results-summary`, `ResultsPanel.tsx:56-102`):
  - [ ] Invalid block (`invalid-result`): `INVALID` / `This plan did not pass the checks. Do not load from it.`
  - [ ] `Cube utilization` (with ` · adjusted by hand` for an edited plan) as a large percentage with one decimal (`cube-utilization`; struck through and red when invalid), `<loaded volume> of <usable volume> usable`, and a bar.
  - [ ] When weights are known and a payload limit is set (`weight-utilization`): `Weight utilization` percentage (`payload-utilization`), bar (red above 100%), `<loaded weight> of <payload> payload`.
  - [ ] When weights are not all known (`geometry-only`): warning `Geometry-only plan — weights not verified` / `No loaded unit has a known weight` or `N loaded unit(s) has/have no known weight`, `so payload, stacking weight and weight distribution were not checked.`
  - [ ] Otherwise (`weight-no-limit`): `Loaded weight <weight> (no payload limit set)`.
- [ ] `Load` (`results-load`): `Units loaded` N of M (`loaded-units`), `Units not loaded` (`unplaced-units`), `Loaded volume`, `Loaded weight` (`loaded-weight`; `unknown`, or with ` (known part only)`).
- [ ] `Remaining capacity` (`results-remaining`): `Volume`, `Payload` (weight, `no limit set` or `not verified`), `Length at the doors` (`remaining-length`), `Load length`.
- [ ] `Weight distribution` (`results-distribution`, only when available): `Front / rear` and `Left / right` split bars with percentages; `On the front support (estimate)` and `On the rear axles (estimate)` with ` of <limit>` when limits are set.
- [ ] `How it was found` (`results-run`): the result statement (`result-statement`), `Runtime` (`runtime`), `Strategy` (`strategy`), `Strategies tried` N of M, and the plan's notes.
- [ ] `Validation` (`results-validation`): pill `Passed` / `INVALID` (`validation-status`); one row per check (`check-<key>`, attribute `data-state` = pass / fail / na) with `Pass`, `Fail (N)` or `Not applicable` and the check's note; violations box (`violations`): `N violation(s)` and up to 100 messages (`Step N: ...`), then `and N more`.
- [ ] `Warnings (N)` (`results-warnings`), most severe first, each with `Problem` / `Warning` / `Note`, ` · step N` and the message.
- [ ] `Freight not loaded` (one plan: what this plan could not take) or `Freight not loaded on any truck` (several plans: what is left after the last) (`results-unplaced`): pill `N unit(s)` or `Everything is loaded`; table (`unplaced-table`, rows `unplaced-row`) with columns SKU, Description, Qty left, Size, Weight, Why; empty text `No freight was left behind.`; a line no longer in the freight list shows `Freight no longer in the list`.
- [ ] `All trucks` (`multi-overview`, two or more plans): `Trailer loads required` (`loads-required`), `Overall cube utilization` (`overall-utilization`), `Units not loaded on any truck` (`multi-remaining`); one row per plan (`multi-row-<load number>`) with truck name, `INVALID` mark, utilization bar and units, selecting that plan; note (`fleet-note`) `Trailer loads are not fleet size: one truck can make several of these trips. This counts the loads needed, not how many vehicles to send.`
- [ ] `Adjust` (`results-adjust`): button `Adjust manually` / `Finish adjusting` (`adjust-button`, disabled while running or outdated); text `Move, turn, lock or remove single units. Every change is checked again.`
- [ ] `Export` (`results-export`): `PDF report` (`export-pdf`), `Excel report` (`export-xlsx`), `CSV assignment` (`export-csv`), `PNG image` (`export-png`), `Print instructions` (`export-print`; all plans when there are several; disabled without loaded units), `Save project` (`export-save-project`); all disabled while busy. For an invalid plan: `This plan is invalid. Exports ask for confirmation and stay marked as invalid.`
- [ ] Exporting an outdated plan asks: `The plan is outdated` / `Freight, truck or settings changed after this plan was made. The export would describe the old plan. Export anyway?` / `Export anyway` (`store.ts:771`).
- [ ] PDF and print take a picture of every plan from the 3D view first (each plan is shown fully loaded for 3 frames, then the earlier view is restored); PNG takes the active plan; failure text `The 3D view is not available, so there is no picture to save.`; the PNG is named `<project name or "load">-truck-<load number>` (`store.ts:750-792`).
- [ ] Printing: the backend's page is loaded into a hidden frame (`data-testid="print-frame"`) and the system print dialog opens; failure toast `Printing could not start: <reason>` (`store.ts:794-826`).


### 2.8 Shared pieces of the pallet sections (`frontend/src/components/wh/shared.tsx`, `wh/labels.ts`)

- [ ] Packing status pill: `Packed` (green) / `In Packing` (amber) (`labels.ts:5`, `shared.tsx:14-16`).
- [ ] Loading status pill: `Not Ready` (neutral), `Ready to Load` (info), `Assigned` (info), `Loaded` (green), `Exception` (red) (`labels.ts:6-8`, `shared.tsx:12-19`).
- [ ] Safety note on every pallet screen (`data-testid="safety-note"`): `Planning aid. It does not replace approved cargo securement procedures, equipment operating requirements or warehouse safety policies. A plan that fits is not thereby safe.` (`shared.tsx:74-81`).
- [ ] Job progress row (`data-testid="wh-job"`): spinner, the stage text (fallback `Consolidating…` / `Planning the load…`) with ` (N%)`, and `Cancel` (`wh-job-cancel`) (`shared.tsx:83-94`). The job is polled 150 ms after its start and then every 300 ms (`store.ts:1014-1034`).
- [ ] Finished pallet jobs: success toast `Consolidation proposed` or `Loading plan ready for review` with the backend's statement; cancelled: information toast `Cancelled. Nothing was changed.`; failure: error toast (fallback `The calculation failed.`) (`store.ts:992-1012`).
- [ ] A pallet job cannot start while an optimization runs (`Cancel the running optimization first.`); pallet actions are refused while a pallet job runs (`Wait for the running calculation to finish, or cancel it.`) (`store.ts:967, 1039`).
- [ ] Pallet actions are carried out one at a time in the order asked; if the project changed while an action was in flight: `The project changed while this was being done. Try again.` (`store.ts:950-980`).
- [ ] Backend error for the warehouse state (`data-testid="wh-error"`): red callout `The pallet figures could not be worked out` (`shared.tsx:96-99`).
- [ ] 200 ms after the project changes while a pallet section is open, the warehouse state is asked again (`store.ts:930-948`).
- [ ] Pallet 3D view (`PalletViewer`, `shared.tsx:106-137`): the pallet deck as a raised floor, the boxes in build order, coloured by the viewer's "colour by" setting; `upTo` shows the first boxes only; no inspector.
- [ ] Pallet positions in words (`labels.ts:28-34`): `No position`; `On the floor, X from the front wall, Y from the left wall`; `ON TOP OF <label> (X from the front wall, Y from the left wall)`; gross weight `not known` when unknown.

### 2.9 Freight section (`frontend/src/components/wh/FreightStatus.tsx`, `data-testid="section-freight-page"`)

- [ ] Empty state: `No freight yet` / `Import the order manifest: order number, SKU, quantities ordered and packed, box sizes, and the pallet label of what is already on a pallet.` with `Import a manifest` (`data-testid="freight-import"`) and `Enter freight by hand` (goes to the Truck section).
- [ ] Totals (`data-testid="freight-totals"`): `Boxes on the manifest` (`total-boxes`), `Packed` (`total-packed`, with a bar of the packed share), `In Packing` (`total-in-packing`, amber when above 0), `On pallets` (`total-on-pallets`), `Packed, on no pallet` (note `Put them on a pallet in Pallets`), `Orders` (note `N% of all boxes packed`).
- [ ] Accounting problem (`data-testid="accounting-problem"`): red callout `The freight count does not add up` with the first problem.
- [ ] Switch `Order lines` (`freight-by-lines`) / `Orders` (`freight-by-orders`); switching clears the selection.
- [ ] Status filter (`freight-filter`): `All statuses`, `In Packing`, `Packed`.
- [ ] Search (`freight-search`, placeholder `Search order, SKU, destination`): lines by SKU, name, order number, destination, order line; orders by number and destination.
- [ ] Selection text (`freight-picked`): `N selected` or `Select rows to update them together`; buttons `Mark Packed` (`mark-packed`), `Mark In Packing` (`mark-in-packing`) act on the selected rows (`set_packed` with a status for lines, `order_status` for orders); `Import`.
- [ ] Table (`freight-status-table`) with a select-all check box (`pick-all`):
  - [ ] Order lines view (`freight-status-row`): Order, Line, SKU, Description, Ordered, Packed (an editable whole number, `qty-packed`), Remaining, On pallets, Status, Pallets (labels), Destination.
  - [ ] Orders view (`order-status-row`): Order (`(no order number)` when empty), Lines, Ordered, Packed, Remaining, On pallets, Status, Pallets, Destination.
- [ ] Packed quantity field: commits on leaving or Enter, Escape restores; a non-integer or refused value restores the old number; tooltip `N on pallets: the packed quantity cannot be lower` (`FreightStatus.tsx:16-32`).
- [ ] At most 400 rows are shown: `Showing the first 400 of N rows. Search or filter to narrow the list; the buttons act on every selected row.`; empty: `Nothing matches.`
- [ ] Footer: `A line is Packed when all its boxes are packed. Sizes, weights and handling rules of the freight are edited in the Truck section.`

### 2.10 Pallets section (`frontend/src/components/wh/Pallets.tsx`, `data-testid="section-pallets-page"`)

#### Left column

- [ ] Heading `Pallets` with (`pallet-count`) `N pallet(s) · M boxes on them`.
- [ ] New pallet: field (`new-pallet-label`, placeholder `Label (empty: generate one)`) and `New` (`new-pallet`; Enter also creates); the new pallet is selected.
- [ ] `Mark Packed` (`pallets-mark-packed`) and `In Packing` for the ticked pallets; `Labels` (`print-labels`: prints labels of the ticked pallets, or of all; disabled when no pallet has boxes); `Excel` (`export-pallets`: the pallet workbook; disabled without pallets).
- [ ] Search (`pallet-search`, placeholder `Scan or type a pallet label, SKU or order`): filters by label, barcode, destination, SKU, order number; Enter with an exact label or barcode selects that pallet and clears the field (barcode scanner use).
- [ ] Filter (`pallet-filter`): `All pallets (N)`, `In Packing`, `Packed`, `Loaded`, `With an exception`, `Emptied by a consolidation` (empty pallets are shown only under "all" and this last entry).
- [ ] List (`pallet-list`), each row (`pallet-row`, attribute `data-label`) with a check box: label, `SIMULATED` and `Exception` pills, packing and loading pills (or `Empty`), `N box(es) · <SKU or "N SKUs"> · <height> high / height not known · <destination>`; empty text `No pallet matches.`
- [ ] `Simulated picking` block: text `For trying the planner without real pallet data: puts the boxes that are on no pallet on random, partly filled pallets labelled SIM-. Recorded pallets are never changed.`; `Seed` field (`sim-seed`, default 1); `Simulate` (`simulate`, disabled when every box is on a pallet); `Remove` (`simulate-clear`, only when simulated pallets exist).

#### Right side: no pallet selected

- [ ] Without freight: `No freight yet` / `Import a manifest first. A manifest with a pallet label column creates the pallets too.` / `Go to Freight`.
- [ ] Otherwise `Choose a pallet` (`Pick a pallet on the left, or scan its label.`) or `No pallets yet` (`Pallets come with an imported manifest (a pallet label column), or make one here and put packed boxes on it.`), and `A pallet is identified by its own label. A SKU never identifies a box or a pallet.`

#### Right side: pallet detail (`data-testid="pallet-detail"`)

- [ ] Title = the label (`pallet-title`); clicking it renames (Enter commits, Escape or leaving cancels).
- [ ] Pills: `Empty`, or packing (`detail-packing`) and loading (`detail-loading`) status; `SIMULATED — not real picking`; `Mixed SKU` / `Single SKU`.
- [ ] `Mark Packed (complete)` (`pallet-mark-packed`) or `Reopen (In Packing)` (`pallet-mark-in-packing`), for a pallet with boxes that is not loaded.
- [ ] `Optimize Pallet` (`optimize-pallet`): asks for a proposed arrangement and switches the view to it.
- [ ] `Label` prints this pallet's label (disabled without boxes).
- [ ] Loaded pallet: `Record unloading` (`pallet-unload`) asks `Was <label> taken off the trailer?` / `Confirm only when the pallet was physically unloaded. It becomes available again for changes and for consolidation.` / `Yes, it was unloaded`.
- [ ] Otherwise a delete button (`pallet-delete`) asks `Delete pallet <label>?` / `Its N box(es) stay on the manifest as packed boxes on no pallet.` / `Delete` (destructive).
- [ ] 3D area: switch `Now` (`show-current`) / `Proposed` (`show-proposed`) when a proposal exists; caption (`arrangement-kind`) `Proposed arrangement (not applied)`, `Confirmed arrangement` or `Estimated arrangement — nobody recorded how this pallet is built`; a `Build step` slider with `K of N` showing the first K boxes.
- [ ] Without a drawable arrangement: `An empty pallet`, or `No arrangement to show` with `By estimate these boxes do not fit on one pallet of this type (about N needed). Check the box sizes and the maximum pallet height.` or `The size of some boxes is not known, so the pallet cannot be drawn.`
- [ ] Callouts: `Exception: <reason>` with the note and a `Clear the exception` link; `Higher than the maximum pallet height (<height>).`; `Heavier than the pallet's maximum gross weight.`; `Still in packing: N more box(es) of its orders are not packed yet.`
- [ ] Proposal card (`pallet-proposal`, `Pallets.tsx:170-227`): pill `Proposed arrangement — not applied`; `The pallet changed since: optimize again` when stale; comparison table (`proposal-compare`) Now / Proposed for `Loaded height` (with `(estimate)` / `not measured`, and `(X lower)`), `Space used inside the outline`, `Layers`, `Top surface covered`, `Gross weight`; validation problems (`This arrangement did not pass the checks`), notes; `A heuristic result, not a proven optimum. Nothing is recorded as rearranged until you confirm that the pallet was physically rebuilt this way.`
- [ ] `Confirm: rebuilt this way` (`proposal-confirm`, disabled when stale or invalid) asks `Was <label> rebuilt as proposed?` / `Confirm only when the boxes physically stand as the build steps say. The pallet's size is then taken from this arrangement.` / `Yes, it was rebuilt`; `Reject` (`proposal-reject`); `Show / Hide the N build steps` (`proposal-steps-toggle`).
- [ ] Build steps (`proposal-steps`): `N. <SKU>, layer L: X from the front edge, Y from the left edge, on the pallet deck / Z above the deck — placed L × W × H (turned, still upright) / (laid on another side)`.
- [ ] Facts: `Outline` (`pallet-dims`) with its source in words (`measured`, `from the confirmed arrangement`, `ESTIMATE, not measured`, `height measured`, `empty pallet`, `not known`); `Boxes` `N (K SKUs)`; `Box weight` (+ `N box(es) of unknown weight`); `Pallet (tare)` (`not entered`); `Gross weight` (`pallet-gross`; `not known`; ` (weighed)`); `Carries on top` (`pallet-capacity`: `Nothing` / `Not known` / weight, pill `verified` / `not stackable` / `UNVERIFIED`, and the reason); `Stack` (`pallet-stack`: `Stands on <label>, banded to it` / `Carries <label>, banded to it`, with `Unstack` (`pallet-unstack`) asking `Was the stack taken apart?` / `The two pallets are recorded as standing by themselves again. Confirm only when they were physically separated.` / `Yes, unstack`); `Destination` (`Mixed: a, b`); `Orders`; `Source` (`Imported with the manifest`, `Entered by hand`, `Label generated here`, `Made by a consolidation`, `SIMULATED picking (not real)`); `Boxes came from`; `On the trailer` (`X from the front wall, Y from the left wall, on top of <label> / on the floor (not as planned)`); the weight note.
- [ ] Collapsible `Measured size, weight and stacking` (`pallet-measure-toggle`; open by default for a packed pallet whose size is an estimate): `Measured length`, `Measured width`, `Measured height (with pallet)` (`measured-height`), `Weighed gross weight` (`measured-gross`), `Can carry on top` (`max-top-load`, hint `Enter it to allow a verified double stack`), `Stacking` select (`By its contents` / `Nothing on top`), check box `May stand on another pallet`.
- [ ] `Contents` table (`pallet-contents`): SKU (and name), Order (`order / line`), Boxes, Box size, Box weight (`not known`), and `Move…` (`move-boxes`): number of boxes, destination (`Off the pallet` or `to <label>`), `Move`, `Cancel`; empty text `No boxes on this pallet.`
- [ ] Add boxes: select `Add boxes of…` (`add-boxes-line`; each line with `(N not on a pallet)`), count field (`add-boxes-count`, placeholder `Boxes`), `Add` (`add-boxes`); or `Every box of the manifest is on a pallet.`
- [ ] `Report an exception…` (`pallet-exception`): a reason select (from `bootstrap.exception_reasons`), `Mark`, `Cancel`.
- [ ] A loaded pallet cannot be edited (no measuring, moving boxes, adding boxes or exceptions).

### 2.11 Consolidation section (`frontend/src/components/wh/Consolidation.tsx`, `data-testid="section-consolidation-page"`)

#### Left column (setup)

- [ ] `Pallets to consolidate` with the button `All eligible (N)` / `Clear` (`pick-all-eligible`).
- [ ] Destination filter (`consolidation-destination`, only with more than one destination): `All destinations` plus each; changing it clears the selection.
- [ ] Pallet list (`consolidation-pallets`): pallets that hold boxes; each with a check box (`consolidation-pick`, disabled when not eligible), label, packing pill, `N box(es) · <height or "height ?"> (est.) · <destination>`, and the reason it is not eligible; empty text `No pallet holds boxes.`
- [ ] `How`: strategy select (`consolidation-strategy`, from `bootstrap.consolidation_strategies`; stored in the pallet settings) with its description; `Target number of pallets` (`consolidation-target`, placeholder `none`); check boxes `Allow different destinations on one pallet` (`allow-mixed-destinations`) and `Keep orders on separate pallets`.
- [ ] `Consolidate N pallets` / `Consolidate Pallets` (`consolidate-button`), enabled with at least two chosen pallets and no running job; hint `Choose at least two pallets. Loaded pallets and pallets with an exception cannot be chosen.`
- [ ] Job progress and the safety note.

#### Right side

- [ ] Plan select (`consolidation-select`, with more than one plan), newest first: `<date> · A → B pallets · <status>`.
- [ ] Empty state: `No consolidation plan yet` / `Choose the partial pallets on the left and a strategy. The result is a proposal: how many pallets remain, which boxes to move where, and how each new pallet is built.` / `To rearrange the boxes of a single pallet, use Optimize Pallet in the Pallets section.`
- [ ] Plan view (`consolidation-plan`, attribute `data-status`): status pill (`consolidation-status`): `Proposed — nothing changed`, `Approved — transfers not confirmed`, `Carried out and confirmed`, `Rejected`; the strategy label and date.
- [ ] `Approve` (`consolidation-approve`; proposed plans; disabled when the plan failed its checks or moves nothing); `Reject` (`consolidation-reject`; proposed or approved); `Transfer list` (`print-transfers`; prints); `Labels` (confirmed plans: prints the labels of the resulting pallets); a remove button (not for approved plans).
- [ ] The statement (`consolidation-statement`); for a proposal: `To modify it, change the pallets, the strategy or the target on the left and consolidate again: the new proposal replaces this one.`
- [ ] Figures for box-moving plans: `Pallets A → B` with `N eliminated (P%)` (`con-pallets`); `Boxes to transfer` with `N move(s) · about M min by hand (assumption)` (`con-transfers`).
- [ ] Figures for stacking plans: `Floor positions A → B` with `N stack(s) of two pallets`; `Boxes moved by hand 0` with `N pallet lift(s) with the handling equipment`.
- [ ] `Tallest pallet A → B`; `Gross weight` with `weights known` or `NOT validated`.
- [ ] `In the selected truck (forecast)` (`con-trailer`): `As the pallets are: ...` and `After this consolidation: ...`, each `N of M pallets, V of product, S stacks, L of floor length` or `not evaluated`.
- [ ] `This plan did not pass the checks` with up to 5 problems; notes as callouts.
- [ ] `Transfers` / `Stacks to build` list (`transfer-list`, rows `transfer-row`): `Transfer N box(es) of <SKU> from <A> to <B>` or `Set <A> on top of <B> and band them together · <height> high · <gross>` with an `UNVERIFIED` pill; in an approved plan each row has a check box and done rows are struck through.
- [ ] Approved plans: `Tick all` (`transfers-all-done`) and `Confirm transfers carried out` / `Confirm stacks built` (`consolidation-confirm`, enabled when every row is ticked), asking `Were all transfers carried out?` / `Confirming updates the pallet records: N box(es) move, M pallet(s) become empty. Confirm only when the boxes physically stand on the pallets named.` / `Yes, update the pallets`, or `Were all stacks built and banded?` / `Confirming records N stack(s) of two pallets. Confirm only when each upper pallet physically stands on the pallet named and the two are banded together.` / `Yes, record the stacks`.
- [ ] Proposal note: `Nothing is moved by approving. After approval, tick each transfer as it is done; the pallet records change only when you confirm them all.` (stacking: `Nothing is stacked by approving. After approval, tick each stack as it is built and banded; ...`).
- [ ] `Resulting pallets` table (`result-pallets`, rows `result-pallet`): Pallet (` (new)`), Boxes, Contents, Height (` (proposed)`), Gross, Boxes from; clicking a row opens its detail (`result-pallet-detail`): label with `New label` / `Not touched`, boxes, height, gross, contents, `From: ...`, layers / outline used / top covered, restrictions, validation problems, and a 3D view of the arrangement or `Stays as it is: no new arrangement.`
- [ ] `Pallets emptied: <labels>. Their labels are kept in the records, as empty, so every box can be traced.`
- [ ] `What was compared` (with more than one candidate): Approach (` ← chosen`), Pallets, Boxes moved, Outline used, In the truck (forecast).


### 2.12 Load Planner section (`frontend/src/components/wh/LoadPlanner.tsx`, `data-testid="section-planner-page"`)

#### Left column (`Controls`, `LoadPlanner.tsx:28-107`)

- [ ] `Truck`: the active truck's name (`planner-truck`) and `L × W × H inside · carries <payload>`; without a truck a warning `No truck yet.` with the link `Add one in the Truck section.`
- [ ] `Planning mode`, two cards: `Plan by Truck` (`mode-by-truck`; `The whole manifest. Pallets that are not ready get a reserved, forecast position.`) and `Plan by Packed Status` (`mode-by-packed`; `Only pallets confirmed as Packed. Nothing in packing is planned.`). Action `load_mode`.
- [ ] In "by packed" mode a check box `Reserve Space for Incoming Freight` (`reserve-space`; `Ready pallets load first; the rest of the manifest is fitted behind them as a forecast.`).
- [ ] Counts line (`planner-counts`): `N pallet(s) packed · N in packing · N loaded · N boxes on no pallet yet`.
- [ ] `Stacking` select (`stack-mode`, from `bootstrap.stack_modes`) with the mode's description; unless the mode is `single`: check box `Stack only pallets of one destination`; check box `Allow unverified stacks` (`allow-unverified`; `Stacks without known weights or load-bearing information. They are marked UNVERIFIED and are not a validated arrangement.`); length field `Clearance above a stack`.
- [ ] `Volume goal for a truck` (`volume-goal`, placeholder `no goal`), in ft³ or m³ according to the length unit, followed by `<unit> of freight (boxes only)`; empty or not positive clears the goal; committed on leaving or Enter; text `The plan is compared with this figure. It does not limit what is loaded. Plan again after changing it.`
- [ ] `Pallet type` fields: `Length` (required), `Width` (required), `Pallet height (deck)`, `Max loaded height` (required), `Pallet weight (tare)` (`tare`; hint `Not entered: gross weights are unknown`), `Max gross weight`, `Equipment lifts up to`, `Equipment lift height`. Each change is a `settings` action.
- [ ] `Plan the load` / `Replan the load` (`plan-load`), disabled without a truck or during a job; job progress; safety note.

#### Centre and right

- [ ] Empty state: `No pallet loading plan yet` / `Choose a planning mode and press Plan the load. The trailer is planned from the pallets, by the same engine and under the same checks as a box-by-box plan.` / `Loose freight that is not on pallets is planned box by box in the Truck section.`
- [ ] Review callout (`plan-review`) when the approved plan needs review and no new plan is pending: `The approved plan needs review`, up to 6 reasons, and `Replan — loaded pallets stay where they are` (`replan`).
- [ ] With both an approved and a new plan: `Showing` switch `New plan (not approved)` (`show-pending-plan`) / `Approved plan, version N` (`show-approved-plan`).
- [ ] 3D trailer with the pallets (section 3.8); clicking a pallet selects it in the list and the other way round.
- [ ] Plan panel (`plan-panel`, attribute `data-pending`): pill (`plan-state`) `New plan — not approved` or `Approved plan, version N`; pill (`plan-valid`) `Passed the checks` or `FAILED the checks`; the statement (`plan-statement`); `Plan by Truck` / `Plan by Packed Status[, space reserved for incoming freight]` and the date.
- [ ] New plan: comparison (`plan-diff`) `Compared with the approved plan: <summary>` with the list of changes and `The N loaded pallet(s) stay exactly where they are.`; field `Reason for this version (optional)` (`plan-reason`); `Approve this plan` (`plan-approve`, disabled when the plan failed its checks); `Reject` (`plan-reject`).
- [ ] Approved plan: `Go to Loading Mode` (`go-loading`) and `Print the steps`.
- [ ] `Result` figures: `Pallets with a position` `A of B` (`plan-placed`); `Double stacks` with `N UNVERIFIED` or `N floor positions` (`plan-stacks`); `Ready to load now` with `N loaded · N reserved`; `Floor used` with `<length> of length left`; `Volume goal <goal>` with `<planned> · P%` and `goal reached` / `<volume> short` `· all freight <volume> = N.NN trucks at the goal` (`plan-volume-goal`, only with a goal); `Volume used (boxes only)` with `P% of <usable> usable · loadable now <volume>` (`plan-product-cube`); `Volume used (pallet outlines)` with `P% of usable · includes pallets and the air inside their outlines` (`plan-outline-volume`); `Volume free` with `usable trailer volume not taken by pallet outlines` (`plan-free-volume`); `Trailer volume (usable)`; `Weight` (`not verified` and `some gross weights are not known` when unknown, else `P% of payload`); `Balance front / rear`.
- [ ] Check list (`plan-checks`): `✓` passed, `–` passed but not verified (` (not verified)`), `✗` failed, each with its label and note.
- [ ] Up to 6 warnings (severity warning or danger) as callouts; the plan's notes.
- [ ] `Left out, and why` (`plan-excluded`): `N pallet(s) still in packing: not planned in this mode.`; `<label>: <reason>`; `<label> was not stacked on: <reason>`.
- [ ] `Pallets in loading order` (`plan-units`, rows `plan-unit` with `data-kind`, `data-placed`): step number (or `–`), label, kind text, pills `Banded stack, loaded as one`, `UNVERIFIED stack`, `Forecast stack`, `Verified stack` (upper pallet); position in words or `Not placed: <reason or "no room">`, gross weight; the first two warnings.
- [ ] `Version history` (`plan-versions`), newest first: `Version N · <date>`, `<reason> · A of B pallets, S stacks · <summary>`.

### 2.13 Loading Mode section (`frontend/src/components/wh/LoadingMode.tsx`, `data-testid="section-loading-page"`)

- [ ] Without an approved plan: `No approved loading plan` / `Loading Mode follows an approved pallet plan. Make one in the Load Planner and approve it.` / `Go to the Load Planner` (`go-planner`).
- [ ] Left column `Loading sequence · version N` with `Print` (the loading steps); progress (`loading-progress`) `K of N moves confirmed loaded[ · M positions reserved for freight that is not ready]`.
- [ ] One step per move: a stack built and banded before loading counts as one step, shown as `<lower> + <upper>` (`LoadingMode.tsx:54-58`).
- [ ] Step list (`loading-steps`, rows `loading-step` with `data-state` = `loaded`, `next`, `waiting`, `todo`): number (a tick when loaded), label, `loaded` / `Next` / `Not ready`, `UNVERIFIED stack`; `banded stack of two, one move` / `on top of <label>` / `floor` · destination (`no destination`). Clicking shows that step.
- [ ] Callouts: `This plan failed validation` / `Do not load from it. Replan in the Load Planner.`; `The plan needs review before loading goes on` (`loading-review`) with up to 3 reasons and the link `Replan in the Load Planner`.
- [ ] Trailer view: shows the pallets up to the step shown, colours by the live status (confirmed pallets as loaded; a planned-ready pallet that is no longer packed as in packing), highlights the step looked at; clicking a pallet goes to its step.
- [ ] Stepper (`loading-stepper`): `Empty truck` (`loading-first`), `Previous step` (`loading-prev`), a slider 0…N (`loading-slider`), `Next step` (`loading-next`), `The whole plan` (`loading-last`), text (`loading-shown`) `Empty truck` or `Step K of N`, and `As loaded now` (`loading-follow`; returns to following the confirmed progress; disabled when already following).
- [ ] Right panel (`loading-panel`), current step: `Load now` / `Loaded` / `Selected` `· step K of N`; the label in large type (`loading-label`); for a banded stack `with <upper> banded on top: one stack, one move` (`loading-stack`); the position in a framed box (`loading-position`); `Turn it a quarter:` / `Straight in:` with `L × W × H (length along the trailer × width × height[ of the stack])`; `Gross weight: … · N box(es) · destination`; the kind (`Loose freight, not on a pallet: <SKU> <name>`, `After consolidation: this pallet is not built yet`, or the status label); `Carries <label> on top later.`; warnings (those starting with `UNVERIFIED` in red).
- [ ] When everything is loaded (`loading-complete`): `Every planned pallet is confirmed loaded` / `Check the securement of the load before the doors are closed.`
- [ ] `Confirm` block: when the next step is not ready (`next-not-ready`): `<label> is not ready` / `The next position is for freight that is still in packing or not built yet. Do not load anything into it. Wait for it, or switch to Plan by Packed Status and replan with what is ready.`
- [ ] Scan field (`loading-scan`, placeholder `Scan or type the pallet label`; label or barcode, not case-sensitive) with `Confirm` (`loading-scan-confirm`) and Enter; an unknown or out-of-turn label is sent to the backend, which answers with the reason; after a confirmation the field is cleared and focused again.
- [ ] Large button (`confirm-loaded`): `<label>[ + <upper>] is / are loaded as shown`, disabled when the next step is not ready; text `Confirm only when the pallet physically stands at the position shown. Nothing is marked as loaded automatically.`
- [ ] `Put somewhere else?` (for a packed, not forecast, not yet loaded step): `Record the actual position…` (`record-elsewhere`) opens `From the front wall` (`actual-x`), `From the left wall` (`actual-y`), check box `Turned a quarter (its width along the trailer)`, select `On the floor` / `On top of <loaded floor pallet>`, `Record <label> there` (`record-elsewhere-confirm`), `Cancel`; confirmation `Record <label> where it actually stands?` / `The position you entered is stored as the pallet's real place on the trailer. The rest of the plan must then be reviewed and replanned around it.` / `Record the actual position`.
- [ ] `Cannot load it: report an exception` (`loading-exception`): `Report an exception for <label>?` / `The pallet is put on hold and left out of the plan, which then needs review.` / `Put on hold` (destructive); records the reason `hold` with the note `Reported in Loading Mode`.
- [ ] `Mistake?`: `Record that <last loaded label> was unloaded` (`undo-last`): `Was <label> taken off the trailer?` / `Its loaded record is removed. Confirm only when it was physically unloaded.` / `Yes, it was unloaded`.
- [ ] Safety note.

### 2.14 Results section (`frontend/src/components/wh/WhResults.tsx`, `data-testid="section-results-page"`)

- [ ] States: `Working out the figures…`; `Nothing to report yet` / `Import freight first.`
- [ ] Heading `Results` with `Export to Excel` (`results-export`, the pallet workbook) and, with an approved plan, `Print the loading steps`.
- [ ] Accounting line (`results-accounting`): green `Every box is accounted for: N on the manifest = N on pallets + N packed on no pallet + N still in packing.` or red `The freight count does not add up` with the problems.
- [ ] `Packing and pallets (as recorded)`: `Boxes` (`res-boxes`), `Packed` (with %), `In Packing`, `Pallets` (`res-pallets`; `N packed · N in packing`), `Pallets loaded` (`res-loaded`; `confirmed by the loader`), `Exceptions`; warning `N of the pallets are SIMULATED picking, not recorded pallets. Figures that include them describe a simulation.`
- [ ] `Consolidation`: `Pallets eliminated (confirmed)` (`N consolidation(s) carried out · N boxes moved`), `Pallets that would be eliminated (proposed)` (`N open plan(s) · not carried out`), `Boxes still to transfer` (`about N min by hand (assumption)`).
- [ ] `Trailer, planned from pallets`: pill `Approved plan, version N` or `FAILED validation`; mode text; without a plan `No approved pallet loading plan.` with the link `Open the Load Planner.`
- [ ] Statement (`results-statement`) and table (`results-table`) with columns `Actual` (confirmed loaded), `Loadable now` (loaded + ready pallets), `Forecast final` (with freight not ready yet) and rows `Boxes`, `Product volume` (`boxes only, each counted once`), `Product cube utilization` (`product volume ÷ usable trailer volume`), `Pallet outline cube utilization` (`pallet outlines ÷ usable trailer volume: includes the pallets themselves and the air inside their outlines`).
- [ ] Figures: `Pallets with a position`, `Confirmed loaded` (`res-confirmed`; `N ready pallets still to load`), `Reserved positions` (`forecast, not to be loaded yet`), `Double stacks` (`N UNVERIFIED` / `N forecast` / `all verified`), `Floor positions` (`P% of the floor`), `Length left at the doors` (`<volume> free`), `Weight` (`P% of the payload` / `no payload limit entered` / `not verified`), `Front / rear`, `Left / right`.
- [ ] `Pallets without a position` (`results-left-out`): `<label>: <reason or "no room">`, `<label> (not planned): <reason>`.
- [ ] Up to 8 warnings; `This project also has N box-by-box plan(s): their results are in the Truck section` (link); safety note.


## 3. 3D viewer

Sources: `frontend/src/components/viewer/TrailerViewer.tsx`, `viewer/scene.tsx`, `viewer/sceneData.ts`, `frontend/src/lib/coords.ts`, `frontend/src/lib/colors.ts`, `frontend/src/lib/capture.ts`. Root element `data-testid="trailer-viewer"`, canvas `data-testid="viewer-canvas"`. The same component is used for the truck (Truck section, Load Planner, Loading Mode) and, in a "pallet" variant, for a single pallet (Pallets, Consolidation).

### 3.1 Coordinates and scene

- [ ] The scene draws exactly the coordinates of the plan: x from the front wall toward the doors, y from the left wall, z up; one centimetre is 0.01 scene units; the engine frame is rotated a quarter turn about x into the y-up scene (`coords.ts:1-33`).
- [ ] Rendering on demand only (no continuous frame loop), device pixel ratio 1 to 2, antialiasing, the drawing buffer is preserved so a picture can be taken (`TrailerViewer.tsx:226-233`).
- [ ] Lights: ambient 1.5; hemisphere white / `#5b6472` 0.9; directional from (6, 12, 9) 1.6 and from (-8, 6, -6) 0.5 (`TrailerViewer.tsx:241-244`).
- [ ] Scene colours (`sceneData.ts:21-30`): light — background `#eef1f5`, floor `#d5dbe4`, walls `#c3cbd7` at 42%, frame `#6b7789`, grid `#b9c1cd` / `#8e99a8`, box edges `#0f1722` at 55%; dark — background `#0d1420`, floor `#1b2638`, walls `#26344b` at 50%, frame `#7b8aa3`, grid `#2c3a52` / `#4a5b78`, edges `#05080d` at 80%.
- [ ] Without working 3D graphics the view shows (`data-testid="viewer-failed"`): `The 3D view could not start: this computer has no working 3D graphics (WebGL). The results, the loading instructions and the exports still work.` (`TrailerViewer.tsx:122-138`).
- [ ] Before a truck exists an empty canvas is shown (`data-testid="viewer-canvas-empty"`) (`TrailerViewer.tsx:563-570`).

### 3.2 Camera

- [ ] Orbit controls without damping: drag to turn, scroll to zoom (speed 0.9), right-drag to move; distance limited to 0.5 .. 160 (`TrailerViewer.tsx:107-119`); the hint line reads `N of M units shown · drag to turn, scroll to zoom, right-drag to move` (`data-testid="viewer-count"`).
- [ ] Perspective camera with a 32 degree field of view (near 0.05, far 800), or an orthographic camera (`True proportions (no perspective)`); switching projection keeps the framing (`TrailerViewer.tsx:26, 73-105, 234-238`).
- [ ] View buttons (`data-testid="view-<key>"`), each with a tooltip (`TrailerViewer.tsx:27-33`): `3D` (`iso`, "Isometric: three-quarter view from the doors"), `Top` ("From above"), `Side` (`left`, "Left side"), `Front` ("From the front wall (cab end)"), `Rear` ("In through the rear doors").
- [ ] `Reset camera` button (`data-testid="view-reset"`) returns to the 3D view.
- [ ] Each view frames the whole truck with a 12% margin for any truck size and window shape; view directions: iso (0.72, 0.5, 0.9) normalized; top straight down with the doors to the right; rear and front slightly from above (0.16) (`coords.ts:51-99`).
- [ ] The camera is re-framed when a view button is pressed or the truck's dimensions change; otherwise the user's own camera position is kept (`TrailerViewer.tsx:84-104`).

### 3.3 Truck drawing

- [ ] Floor, front wall, left wall, right wall, roof (70% of the wall opacity) and rear doors can each be shown or hidden; walls face inward so the ones between the camera and the load do not hide it; the outline of the body is always drawn (`scene.tsx:294-360`).
- [ ] Rear doors: two leaves swung open against the sides and the outline of the door opening (door width and height, centred) (`scene.tsx:343-356`).
- [ ] Defaults: all walls on except the roof; see-through walls on (`store.ts:30-33`).
- [ ] `See-through walls` button (`data-testid="walls-toggle"`): tooltips `Walls are see-through. Click for solid walls.` / `Walls are solid. Click for see-through walls.`; solid walls are fully opaque (`TrailerViewer.tsx:155-158, 323-332`).
- [ ] Floor grid (`scene.tsx:384-407`, `sceneData.ts:40-56`): every foot with imperial lengths, heavier lines every 2 ft (truck up to 400 cm), 4 ft (up to 900 cm) or 8 ft; every 50 cm otherwise, heavier every 100 cm or 200 cm (above 900 cm).
- [ ] Text labels (HTML elements kept on their 3D points each frame, hidden when off screen) (`scene.tsx:254-283`, `sceneData.ts:58-114`): `Front wall (cab)` and `Rear doors` above the ends; with measurements on, distance markers along the left edge at the heavier grid lines and the total length at the rear; the name of every built-in structure above it.
- [ ] Structures: solid structures as grey blocks (72% opaque) with edges; areas to keep clear as a faint red (`#d64545`) box with a red outline (`scene.tsx:362-382`).
- [ ] Free space at the doors (when the option is on, a load length is known and the whole load is shown): a green shaded floor area from the end of the load to the doors with a measuring line and the label `Free at the doors: <length>`; not drawn when 1 cm or less (`scene.tsx:409-430`, `sceneData.ts:90-104`, `TrailerViewer.tsx:207`).
- [ ] Pallet variant: only the floor is drawn (no walls, no end labels, no distance markers) (`TrailerViewer.tsx:149, 211, 246`).

### 3.4 Freight drawing and performance

- [ ] All boxes are drawn as instanced unit cubes: one draw call for the solid boxes and one for the see-through boxes, whatever the load size; hidden boxes are scaled to zero rather than removed (`scene.tsx:19-85`).
- [ ] See-through boxes (50% opaque): freight of type "irregular", or whatever the caller marks as a forecast (`TrailerViewer.tsx:192`).
- [ ] Outlines of all drawn boxes as one set of line segments (option `Outlines`, default on) (`scene.tsx:97-124`).
- [ ] Option `Outline freight still to load` (default off): boxes of later steps are drawn as outlines only (`TrailerViewer.tsx:190, 253`).
- [ ] SKU labels on freight (button `data-testid="labels-toggle"`, tooltips `Show SKU labels on the freight` / `Hide the SKU labels`, default off): one sticker on the top and one on the door-side face of every drawn box, all in one draw call from one texture atlas; the text is the SKU, else the name, else `Row N`; cell size 256 px up to 256 lines, 128 px up to 1024, else 96 px; a sticker is at most 90 cm wide (`scene.tsx:135-251`, `sceneData.ts:82-88`).
- [ ] The unit being loaded now is yellow (`#ffd400`) with a heavy dark frame; the selected unit has a heavy frame (white in the dark theme) (`TrailerViewer.tsx:191, 255-256`, `scene.tsx:126-133`).
- [ ] Measurements (option, default on): for the selected (or current) unit, dashed lines to the front wall, the left wall and the floor with the three distances as labels (`scene.tsx:453-466`, `sceneData.ts:106-114`).
- [ ] When one step is drawn as several boxes (a pallet with its boxes) the frame and measurements use the outline of the whole (`TrailerViewer.tsx:46-47, 203-204`).
- [ ] The scene is redrawn only when something changed (`invalidate` after each update).

### 3.5 Colour by

- [ ] `Colour by` select (`data-testid="color-by"`; hidden when the caller supplies its own colours): `SKU` (default), `Category`, `Destination`, `Weight`, `Loading sequence`, `Freight type` (`colors.ts:47-55`, `TrailerViewer.tsx:316-322`).
- [ ] SKU / Category / Destination: the 7 classes with the most loaded volume get a hue, in this order: blue `#257de0`, orange `#f47230`, aqua `#00b894`, violet `#6a4ce2`, magenta `#ee7fac`, green `#008a17`, red `#ec4647` (dark theme: `#338ced`, `#e76624`, `#00a888`, `#9887ef`, `#e24d8b`, `#0aac23`, `#eb6263`); the rest share `Other (N SKUs/categories/destinations)` in grey `#8792a2`; units without a value are `No SKU` / `No category` / `No destination` in `#c3c9d2` (dark `#4b5462`); note `The 7 with the most loaded volume have their own colour.` (`colors.ts:15-105`).
- [ ] SKU class = SKU, else name; destination class = destination, else `Stop N`.
- [ ] Weight: up to 6 equal bands from the lightest to the heaviest unit weight on a light-to-dark blue ramp, labelled with the weights in the display unit; `Weight unknown` in grey; note `Weight of one unit. Darker is heavier.` (`colors.ts:136-169`).
- [ ] Loading sequence: up to 6 bands of consecutive steps (`Steps a–b`), light to dark; note `Lighter loads first, darker loads last.` (`colors.ts:171-185`).
- [ ] Freight type: carton grey, pallet blue, crate orange, long item aqua, appliance violet, irregular magenta, furniture green (`colors.ts:29-37, 187-196`).
- [ ] Colours depend only on the plan, never on what is currently visible (`colors.ts:122-127`).

### 3.6 Legend, layers, selection

- [ ] Legend (`data-testid="legend"`, bottom left, at most 45% of the height): titled with the colouring, collapsible (`Hide` / `Show`); each class a toggle with swatch, label and unit count that hides or shows that class (tooltip `Hide <label>` / `Show <label>`); a `Load now` row in yellow while stepping; the scheme's note (`TrailerViewer.tsx:416-458`).
- [ ] Hidden classes belong to one colouring: choosing another colouring shows everything again (`TrailerViewer.tsx:159-177`).
- [ ] Status legend (`data-testid="status-legend"`) in place of the legend when the caller supplies colours: a title and fixed entries (see-through entries at half opacity), plus `Load now` (`TrailerViewer.tsx:399-415`).
- [ ] Layer by layer (`data-testid="layers-button"`, disabled with fewer than two levels): a popover `Layer by layer` / `Show the load from the floor up to a height.` with a slider (`layers-slider`) over the distinct heights at which units stand (heights within 1 mm are one level); text (`layers-text`) `Everything` or `Units standing at <height> or lower`, and `Level N of M` (`TrailerViewer.tsx:166-170, 343-365`, `lib/project.ts:120-128`).
- [ ] Display options popover (`data-testid="display-options"`): `Freight` — `Outlines`, `Measurements`, `Free space at the doors` (`free-space-toggle`), `Outline freight still to load`; `Truck` — `Left wall`, `Right wall`, `Front wall`, `Rear doors`, `Roof`, `Floor`; `Camera` — `True proportions (no perspective)` (`TrailerViewer.tsx:366-394`).
- [ ] All viewer options are stored in the preferences (`store.ts:186-193`).
- [ ] Hovering a unit shows `Step N · <SKU or name> #<unit>` at the bottom right (`TrailerViewer.tsx:461-473`).
- [ ] Clicking a unit selects it; clicking empty space clears the selection (`TrailerViewer.tsx:205, 230`).
- [ ] Inspector card of the selected unit (`data-testid="inspector"`, `TrailerViewer.tsx:499-561`): `Loading step N · unit K of Q` (`inspector-step`), SKU (`inspector-sku`; `No SKU`), name, description, close button; rows `Size as placed`, `Weight` (`unknown`), `Orientation`, `From front wall`, `From left wall`, `From right wall`, `Above floor`, `Rests on` (`Floor` or the units below), `Base supported` (percent), `Weight on top` (when the weight is known), `Path from doors` (`Clear`, `Blocked by earlier freight`, `Not checked`), `Type`, `Category`, `Delivery stop`, `Destination`, `Order`; then `Stacking and handling` chips: `This side up` / `Do not turn`, `Fragile`, `Floor only`, `Nothing on top` or `Carries up to <weight>`, `Stack N high at most`, `Stack up to <height> high`, flags `Tall stack: secure` (tip_risk) and `Out of reach` (reach_exceeded), `Position locked`, or `No restrictions`; and the handling text.

### 3.7 Pictures

- [ ] A picture of the view is taken as a PNG data URL with a white background (the scene is rendered once with white, captured, and rendered again) (`scene.tsx:432-451`, `lib/capture.ts`).
- [ ] Used for the PNG export, the PDF report and the printed instructions (section 5.6).

### 3.8 Pallets and decks in the truck view (Load Planner, Loading Mode)

See sections 2.8, 2.12 and 2.13: every pallet is drawn as its deck with its boxes on it, coloured by status, with forecasts see-through.


## 4. Backend API

The interface reaches the backend through exactly one function, `call(method, params) -> JSON text`
(`src/wcapp/api.py` `Api.call`, lines 54-78; contract in `docs/api-contract.md`).

### 4.1 Transport and envelope

- [ ] One entry point `Api.call(method, params)`; `params` may be a JSON string, a map or nothing; a blank string or a non-object becomes `{}` (`api.py:57-60`).
- [ ] A method name `X` is dispatched to handler `m_X`; an unknown name answers `{ok:false, error:"Unknown method '<name>'."}` (`api.py:61-63`).
- [ ] Every answer is an object: `{ok:true, ...}` or `{ok:false, error:"<text for the user>"}`; `call` never throws (`api.py:54-78`).
- [ ] `PlanError`, `ImportFailure`, `ProjectError` (and `WarehouseError`, a `PlanError` subclass in `warehouse.py`) are answered with their own message, unlogged (`api.py:26, 66-67`).
- [ ] A missing key / wrong type / bad value answers `The request could not be handled: '<key>' is missing.` or `The request could not be handled: <text>.` and is logged (`api.py:68-71`).
- [ ] Any other fault answers `Something went wrong inside the application: <text>` and is logged (`api.py:72-74`).
- [ ] A result containing NaN/Infinity answers `The result contained a number that cannot be shown.` (`api.py:75-78`).
- [ ] Faults are appended to `<data dir>/errors.log` as `--- <ISO time, seconds> <method>` followed by the stack trace; a failure to write the log is ignored (`api.py:80-85`).
- [ ] Desktop transport: `window.pywebview.api.call(method, JSON.stringify(params))` resolving to a JSON string; only `call` is exposed (`app.py:76-83`, `frontend/src/api.ts`).
- [ ] Development transport (not part of the product): `POST /api/call/<method>` on 127.0.0.1:8765, `GET /api/file/<name>` for exported files, Origin check for 127.0.0.1/localhost (`src/wcapp/devserver.py`).
- [ ] Everything crossing the boundary is metric: `*_cm`, `*_kg`, `*_m3`; 1 in = 2.54 cm, 1 ft = 30.48 cm, 1 lb = 0.45359237 kg (`docs/api-contract.md:19-21`).
- [ ] Coordinates: `x` from the front wall toward the doors, `y` from the left wall (standing at the doors looking in), `z` above the floor; a unit occupies `x..x+l, y..y+w, z..z+h` (`docs/api-contract.md:23-25`).
- [ ] Backend state is limited to: open import files by token (at most 4, oldest dropped: `MAX_IMPORTS`, `api.py:27, 172-178`), jobs, preferences, saved trucks, recent list, `startup_project`, the `dirty` flag (`api.py:43-51`).
- [ ] File names offered for saving are cleaned: characters `<>:"/\|?*` and control characters become spaces, leading/trailing spaces and dots removed, cut to 80 characters, fallback `export` (`api.py:30-32`).
- [ ] Base64 payloads accept a bare string or a `data:...;base64,` URL; undecodable data answers `The file could not be read.` (`api.py:35-39`).
- [ ] **Save result** (`Api._save`, `api.py:100-125`): with `path` given, write there; in the desktop program show the native *Save as* dialog with filters `<kind> (*<ext>)` and `All files (*.*)` and the suggested name, append the extension when the chosen name lacks it, and answer `{ok:true, cancelled:true}` when dismissed; otherwise write into the output folder and add `download: "/api/file/<name>"`. Answer `{ok:true, saved:"<path>"}`.
- [ ] Without a window and without an output folder: `There is nowhere to save the file.` (`api.py:113-114`).
- [ ] Write failure: `The file could not be saved: <reason>. Check that it is not open in another program and that you may write to that folder.` (`api.py:117-121`).
- [ ] Files are written atomically: temporary file `.~*.tmp` next to the target, flush, fsync, rename; the temporary file is removed on failure (`storage.py:82-97`).

### 4.2 Methods

| Method | Parameters | Result | Errors / notes | Source |
|---|---|---|---|---|
| `bootstrap` | `{}` | `ok, app_version, engine_version, desktop, presets[], custom_trucks[], freight_types[], structure_kinds[], modes[], objectives[], import_fields[], length_units ["in","ft","cm","mm","m"], weight_units ["lb","kg"], unplaced_reasons{}, default_settings{}, limits{max_units, max_import_rows, max_time_limit_s}, stack_modes[], consolidation_strategies[], pallet_settings{} (defaults), exception_reasons[], prefs{}, recent[], startup_project` | none | `api.py:128-144` |
| `set_dirty` | `{dirty: bool}` | `{ok}` | Remembers whether the interface has unsaved changes; asked about when the window closes | `api.py:146-148`, `app.py:94-101` |
| `set_prefs` | `{prefs: {...}}` | `{ok, prefs}` | Only keys `units`, `theme`, `viewer` are kept; map values are merged into the stored map, others replace | `api.py:150-151`, `storage.py:118-128` |
| `save_custom_truck` | `{label, truck, key: null or "c-..."}` | `{ok, custom_trucks}` | `Give the saved truck a name.`; first truck problem message; label cut to 80 characters; a new key is `c-` + 8 hex digits; an existing key is replaced in place | `api.py:153-154`, `storage.py:175-189` |
| `delete_custom_truck` | `{key}` | `{ok, custom_trucks}` | none | `api.py:156-157`, `storage.py:192-194` |
| `check_truck` | `{truck}` | `{ok:true, problems:[{field,message}], usable_volume_m3 (4 decimals, null when there are problems), truck (normalized)}` | `ok` is true whenever the call worked | `api.py:159-163` |
| `import_open` | `{filename, data_b64}` | Import preview with `token` | `ImportFailure` messages (see 5.5) | `api.py:172-178` |
| `import_preview` | `{token, sheet?, mapping?, length_unit?, weight_unit?, overrides?}` | Import preview | `That file is no longer open. Choose the file again.` | `api.py:166-183` |
| `import_commit` | `{token, ...same options, skip_invalid}` | `{ok, lines[], import_info{}, skipped_rows[], pallets[], notes[]}` | Fails when rows are invalid and `skip_invalid` is false, or a unit is not chosen | `api.py:185-188`, `importer.py Import.commit` |
| `template` | `{units: "imperial" or "metric", format: "xlsx" or "csv"}` | Save result; file name `WarehouseCube-Excel-Template`, kind `Excel workbook` / `CSV file` | anything other than `metric` is imperial; anything other than `csv` is xlsx | `api.py:190-194` |
| `check_lines` | `{lines[]}` | `{ok, problems:[{line_id, field, severity, message}], summary{}, lines[] (normalized)}` | Adds warning `Duplicate record: same SKU, order and destination as another record.` for a repeated duplicate key when the SKU is not empty | `api.py:197-207` |
| `input_hash` | `{trucks[] (or truck), lines[], settings}` | `{ok, hash}` | With `planning = "single"` only the first truck counts | `api.py:209-216` |
| `optimize_start` | `{trucks[], lines[], settings, keep: null or {plan, steps[]}}` | `{ok, job_id: "job-" + 10 hex}` | see 4.3 | `api.py:219-220`, `jobs.py:19-73` |
| `job_status` | `{job_id}` | `{ok, job_id, state: running/done/cancelled/error, progress 0..1 (4 decimals; 1.0 when not running), stage (the state name capitalized when not running), elapsed_s (2 decimals), best: null or {truck, cube_utilization, loaded_units, total_units}, error, result (only when done/cancelled)}` | `That optimization is no longer available.` | `api.py:222-223`, `jobs.py:306-319, 335-339` |
| `job_cancel` | `{job_id}` | same as `job_status` (state `cancelled`) | same | `api.py:225-228`, `jobs.py:273-294` |
| `plan_check` | `{plan}` | `{ok, plan}` re-checked, renumbered, with summary, warnings, validation, instructions | `PlanError` messages of `planner.check_plan` | `api.py:230-231` |
| `plan_orientations` | `{plan, line}` | `{ok, orientations:[{l,w,h,turn}]}` | `line` defaults to -1 | `api.py:233-234` |
| `wh_state` | `{project}` | Warehouse answer (4.4) | `WarehouseError` messages | `api.py:254-255` |
| `wh_apply` | `{project, action:{type,...}}` | Warehouse answer with `message` | Refused actions answer `{ok:false, error}` and change nothing | `api.py:257-260` |
| `wh_import` | `{project, lines[], pallets[], mode: "replace" or "update"}` | Warehouse answer with `message` | `mode` defaults to `replace` | `api.py:262-265` |
| `wh_job_start` | `{kind: "consolidate" or "load_plan", project, request}` | `{ok, job_id}` | `That kind of job is not known.`; for `load_plan` the active-truck check runs before the job starts | `api.py:267-271`, `jobs.py:21-27` |
| `export_pallets_xlsx` | `{project, units}` | Save result; name `<project name or "Load"> - pallets and loading.xlsx`, kind `Excel workbook` | | `api.py:273-277` |
| `print_pallets` | `{project, what: "labels"/"loading"/"transfers" (default labels), units, labels?, id?}` | `{ok, html}` | The handler reads the consolidation/plan identifier from `id` (the contract document says `plan_id`) | `api.py:279-285` |
| `project_save` | `{project, path: null or path}` | Save result + `recent[]`; default name `<project name or "Untitled load">.warehousecube`, kind `WarehouseCube project` | `ProjectError` from `clean_project(recheck=False)` | `api.py:288-295` |
| `project_open` | `{path: null or path}` | `{ok, project, path (resolved), recent[], notices[]}` or `{ok:true, cancelled:true}` | `Choose a project file to open.` (no path, no window); `The project file is too large.`; `The project file could not be found or read. It may have been moved or deleted.` (the path is also removed from the recent list); all `clean_project` errors | `api.py:303-321` |
| `project_open_bytes` | `{filename, data_b64}` | same, `path: null`, recent list unchanged | same | `api.py:323-324` |
| `recent_remove` | `{path}` | `{ok, recent}` | | `api.py:326-327` |
| `export_pdf` | `{project, plan_ids: [] or null, units, images: {plan id: PNG data URL}}` | Save result; name `<project name> - loading report.pdf`, kind `PDF document` | project is cleaned and every plan re-checked first | `api.py:329-337` |
| `export_xlsx` | `{project, plan_ids, units}` | Save result; name `<project name> - loading report.xlsx` | same | `api.py:339-342` |
| `export_csv` | `{project, plan_ids, units}` | Save result; name `<project name> - freight assignment.csv`, kind `CSV file` | same | `api.py:344-347` |
| `export_png` | `{image: PNG data URL, suggested_name}` | Save result; default name `trailer`, kind `PNG image` | Data must begin with the PNG signature, else `The picture of the trailer could not be made.` | `api.py:349-353` |
| `print_html` | `{project, plan_ids, units, images}` | `{ok, html}` (self-contained printable page) | | `api.py:355-357` |

### 4.3 Jobs (`src/wcapp/jobs.py`)

- [ ] A job runs in a separate process (spawned), reports through a queue, and a listener thread polls it every 0.25 s (`jobs.py:215-271`).
- [ ] Only one job at a time: starting a job cancels every other job; at most the last 3 finished jobs plus the new one are remembered (`jobs.py:326-333`).
- [ ] Request validation (`jobs.prepare`, `jobs.py:19-73`) with messages:
  - [ ] `Add a truck before optimizing.`
  - [ ] `<truck name or "The truck">: <first truck problem>`
  - [ ] `Two freight records have the same identifier. Import the freight again.`
  - [ ] `There is no freight that can be planned. Import freight, or correct the records that are marked as invalid.`
  - [ ] `This freight list has N units. One optimization handles up to 50,000.` (numbers with thousands separators; limit `planner.MAX_UNITS`)
  - [ ] keep: `A locked unit stands on freight that is not locked. Lock the freight it stands on as well, then re-optimize.`
  - [ ] keep: `That plan cannot be re-optimized. Optimize the load again.`
- [ ] With `planning = "single"` and no `keep`, only the first truck is used (`jobs.py:70-71`).
- [ ] `keep` (re-optimize the rest): the listed steps become fixed rows; the plan's own truck, lines and settings are used, with only `mode` and `time_limit_s` taken from the request; result message `The freight that was not locked was planned again around the locked units.`; `remaining` is null (`jobs.py:47-69, 100-107`).
- [ ] Multi-truck run (`jobs.run`, `jobs.py:109-163`): trucks are filled in the order given, each offered what is left, with per-line unit offsets so unit numbers continue across trucks.
- [ ] Automatic allocation: after the listed trucks, copies of the truck with id `auto_truck_id` (or the last truck) are added with id `<id>-auto<n>` and name `<name or "Truck"> (added <n>)` until nothing remains, a truck takes nothing, or `max_trucks` plans exist (`jobs.py:114-128, 151-152`).
- [ ] Progress stage prefix `Truck <n> of <expected>: ` (without ` of <expected>` when allocating automatically); expected count estimated as remaining volume / (0.8 x usable volume) (`jobs.py:132-141`).
- [ ] A truck that takes nothing is not kept in multi-truck mode; in single mode the (empty) plan is still returned (`jobs.py:151-160`).
- [ ] `remaining` rows `{line_id, count, reason, reason_text}`: unplannable lines get `missing_info`; otherwise the reason of the last truck, else `not_planned` (no plans) or `no_truck`; when the truck limit was hit `space` becomes `no_truck` (`jobs.py:166-191`).
- [ ] Finish messages: `N of M units are on the truck.` (single) or `N of M units are on K truck load(s). The number of loads is not the number of vehicles needed: one vehicle can make several trips.` (`jobs.py:194-200`).
- [ ] Cancel: the worker is terminated (kill after 2 s); the result holds the finished trucks plus the best checked plan of the truck in progress, `cancelled:true`, message `Optimization cancelled. The best checked plan found so far was kept.` or `Optimization cancelled. No plan had been found yet.`; for consolidate / load_plan jobs: `Cancelled. Nothing was changed.` with no plans (`jobs.py:273-304`).
- [ ] Worker faults: `The optimization stopped because of an internal error: <text>`; a worker that dies silently: `The optimization process stopped unexpectedly.` (`jobs.py:203-212, 243-248`).
- [ ] `load_plan` job: runs `loadplan.make_plan`, stores the record in `load.pending`, returns `{kind, project:{pallets, load}, message: record.statement}` (`jobs.py:80-87`).
- [ ] `consolidate` job: runs `palletize.consolidate` (with trailer fit only when the project has trucks), replaces any earlier `proposed` consolidation, returns `{kind, project:{pallets, consolidations}, plan_id, message: plan.statement}` (`jobs.py:88-98`).
- [ ] All jobs are killed when the application shuts down (`jobs.py:341-343`, `api.py:87-88`).

### 4.4 Warehouse answer and actions

- [ ] Warehouse answer (`Api._wh_answer`, `api.py:239-252`): `{ok, project:{lines, pallets, pallet_settings, consolidations, load}, views[] (one per pallet, each with capacity and eligible added), totals{}, orders[], review{needs_review, reasons[]}, results{}, message?}`.
- [ ] Every action is applied to a copy and followed by the accounting check; a refused action changes nothing (`warehouse.apply`).
- [ ] Action types and fields (`docs/api-contract.md:398-420`; handlers in `warehouse.py`, `palletize.ACTIONS`, `loadplan.ACTIONS`): see section 6 for each rule and message.

| Action type | Fields |
|---|---|
| `set_packed` | `line_ids`, and `qty` or `status` (`packed` / `in_packing`) |
| `order_status` | `orders`, `status` |
| `pallet_create` | `label?` (generated when empty), `barcode?`, `destination?` |
| `pallet_update` | `label`, `patch` |
| `pallet_status` | `labels`, `status` |
| `pallet_assign` / `pallet_unassign` | `label`, `line_id`, `count` |
| `pallet_transfer` | `from`, `to`, `line_id`, `count` |
| `pallet_delete` | `label` |
| `pallet_exception` | `label`, `reason`, `note?`, or `clear: true` |
| `pallet_unload` | `label` |
| `optimize_pallet` | `label` |
| `arrangement` | `label`, `decision`: `confirm` / `reject` |
| `simulate` / `simulate_clear` | `seed` |
| `settings` | `patch` of `pallet_settings` |
| `consolidation_decide` | `id`, `decision`: `approve` / `reject` |
| `transfer_done` | `id`, `index` or `all`, `done` |
| `consolidation_confirm` / `consolidation_delete` | `id` |
| `load_mode` | `mode`: `by_truck` / `by_packed`, `reserve` |
| `load_decide` | `decision`: `approve` / `reject`, `reason?` |
| `load_clear` | |
| `confirm_load` | `label` (or barcode); `actual?` `{x_cm, y_cm, rotated, on}` |

(Further action types found in the code are listed in section 6.)


## 5. Data and files

### 5.1 Where data is stored (`src/wcapp/storage.py`)

- [ ] Data folder: `%APPDATA%\WarehouseCubeApp`; the environment variable `WAREHOUSECUBE_DATA_DIR` overrides it; without `APPDATA` it falls back to `~/.config/WarehouseCubeApp` (`storage.py:64` `data_dir`).
- [ ] Files in it: `prefs.json` (preferences and the recent list), `trucks.json` (saved truck configurations), `errors.log` (unexpected errors, written by `api.py` / `app.py`).
- [ ] Files are written atomically: to a temporary file in the same folder, then renamed over the target (`storage.py:82` `write_atomic`); used for the project file and all exports too.
- [ ] The embedded browser profile is kept in `%LOCALAPPDATA%\WarehouseCubeApp\webview` (`app.py`); a JavaFX rewrite has no such folder but must not write next to the executable.
- [ ] Nothing is sent over the network; there is no account, telemetry or update check (`README.md`, `docs/architecture.md`).

### 5.2 Preferences (`storage.py:105-128`)

- [ ] Stored keys: `units` (`{length, weight}`; default `in` / `lb`), `theme` (default `light`), `viewer` (the 3D viewer's options). Unknown keys in `set_prefs` are ignored; dictionary values are merged with what is stored.
- [ ] The interface stores preferences 400 ms after a change (`store.ts:168-178`; section 1.11).
- [ ] Note: the interface also sends `panels` (left / right panel open), which the backend does not keep (`store.ts:176`, `storage.py:118-128`; see section 8).

### 5.3 Recent files (`storage.py:131-160`)

- [ ] At most 10 entries (`MAX_RECENT`), newest first, each `{path, name, saved_at, exists}`; `exists` is checked when the list is read.
- [ ] A project is added on save and on open; opening a missing file from the list offers to remove the entry (`recent_remove`).

### 5.4 Saved truck configurations (`storage.py:164-200`)

- [ ] `trucks.json` holds `{key, label, truck}` records; label defaults to `Saved truck`; saving with an existing key replaces that record; `custom_truck_delete` removes one.
- [ ] They appear in the Add truck dialog under the saved configurations (section 2.2).

### 5.5 Built-in truck presets (`src/wcapp/website_presets.py:38-55`, `storage.py:46` `presets`)

- [ ] Eleven presets, in the order of `storage.PRESET_ORDER`, each with interior length, width, height, door size and payload as typical values, `verified: false`, and a note that the values are typical; the list with all dimensions is in section 2.2.
- [ ] A preset truck stays marked "typical values, not verified" until the user ticks Verified (warning text in section 6.9).

### 5.6 Project file (`storage.py:26-28, 202-340`; `frontend/src/lib/project.ts`)

- [ ] Extension `.warehousecube`; UTF-8 JSON, compact; `format: "warehousecube-project"`, `version: 2`.
- [ ] Saved fields: `name`, `units`, `trucks`, `active_truck_id`, `lines`, `settings`, `plans`, `remaining`, `import_info`, `pallets`, `pallet_settings`, `consolidations`, `load`, plus `app_version`, `engine_version`, `saved_at` added on save (`storage.py:326` `project_bytes`; field list in `frontend/src/types.ts:168-184`).
- [ ] Version 1 files (no pallets) open: missing pallet fields get their defaults (`warehouse.normalize`, `warehouse.py:250`); they are saved as version 2.
- [ ] Maximum size 200 MiB (`MAX_PROJECT_BYTES`): `The project file is too large.`
- [ ] Refusals on open (`storage.py:220-340`): `This is not a WarehouseCube project file, or it is damaged.`; `This is not a WarehouseCube project file.`; `This project file has no valid version number.`; `This project was saved by a newer version of WarehouseCubeApp (file version N). Update the application to open it.`; `The project file is damaged: '<key>' is missing.`; `The project file is damaged: it contains entries that are not trucks or freight.`; `The project file is damaged: two freight records share an identifier.`
- [ ] Clean-up on open: name cut to 200 characters (default `Untitled load`); trucks without an id get `t-` + 8 hex digits and unnamed trucks `Truck N`; every truck, freight line and setting is normalized (sections 6.1–6.3).
- [ ] Every stored plan is checked again from its coordinates on open (`planner.check_plan`): unreadable plans are dropped with the notice `N stored loading plan(s) was/were unreadable and left out. Optimize again to make a new plan.`; plans that fail are kept, marked invalid, with `N stored loading plan(s) does/do not pass the checks and is/are marked invalid.`
- [ ] The stored pallet loading plan is checked again too (`loadplan.recheck`, `loadplan.py:1277`): `The stored pallet loading plan does not pass the checks and is marked invalid.`; bookkeeping problems give `The pallet records of this file do not add up: ...`
- [ ] Notices from opening are shown as toasts (section 1.6).
- [ ] Autosave: none. Unsaved-changes handling is in section 1.6.

### 5.7 Import formats (`src/wcapp/importer.py`)

- [ ] File types: `.xlsx`, `.xlsm` (openpyxl, read-only, cached values), `.xls` (xlrd), `.csv`, `.txt`, `.tsv`; type is taken from the extension, else from the first bytes (`PK`, OLE signature) (`importer.py:362-375`). Otherwise: `Unsupported file type. Use an Excel workbook (.xlsx, .xls) or a CSV file.`
- [ ] Limits: file at most 60 MB (`The file is larger than 60 MB.`); unzipped workbook at most 300 MB (`The workbook is too large to open.`); at most 20,000 data rows per sheet (`The sheet has more than 20,000 rows. Split it into smaller files.`); the preview returns at most 2,000 rows and 500 issues (`importer.py:30-34`).
- [ ] CSV: encodings tried in order UTF-8 (with BOM), UTF-16, Windows-1252; delimiter detected among `, ; tab |` (`importer.py:274-291`). Errors: `The file is not readable text. Save it as CSV (UTF-8) or as .xlsx.`, `The file is empty.`
- [ ] Workbooks: hidden sheets are skipped (`The workbook has no visible sheet.`); a sheet that cannot be read is listed in `unreadable_sheets`; errors `This is not an Excel workbook (.xlsx). If it is an old .xls file, check its extension.`, `The workbook could not be opened: ...`, `The .xls workbook could not be opened: .... Save it as .xlsx and try again.`
- [ ] Table shape: the first non-empty row holds the column names (`The sheet is empty.`, `The first row must contain the column names.`); empty rows are skipped but row numbers stay those of the spreadsheet; unnamed columns become `Column N`; repeated names get ` (2)`, ` (3)` (`importer.py:250-271`).
- [ ] Cell reading: booleans become `yes` / `no`; whole floats lose the `.0` (`importer.py:236-247`).
- [ ] The first sheet whose headers match length, width and height is preselected (`importer.py:431-437`).
- [ ] The 31 importable fields, in groups (`importer.py:36-72`):
  - [ ] Identity: `sku` "SKU / item ID", `name` "Product name", `description` "Product description".
  - [ ] Size and weight: `quantity` "Quantity", `length` "Length" (required), `width` "Width" (required), `height` "Height" (required), `size` "Size in one column (W 33 x D 24 x H 34.5 in)", `weight` "Weight per unit".
  - [ ] Stacking: `stackable` "Stackable (yes/no)", `max_load` "Maximum stacking weight (carried on top)", `max_stack` "Maximum stacking layers", `max_stack_height` "Maximum stacking height", `fragile` "Fragile (yes/no)", `floor_only` "Floor only (yes/no)".
  - [ ] Orientation: `upright` "Upright only (yes/no)", `rotation` "Allowed rotations (any / upright / fixed)".
  - [ ] Other: `freight_type` "Freight type", `category` "Product category", `destination` "Destination", `stop` "Delivery stop", `priority` "Priority", `order_number` "Order number", `handling` "Handling restrictions".
  - [ ] Packing and pallets: `order_line` "Order line number", `qty_packed` "Quantity packed", `qty_remaining` "Quantity remaining (not packed yet)", `packing_status` "Packing status (Packed / In Packing)", `pallet_label` "Pallet label", `pallet_barcode` "Pallet barcode", `pallet_status` "Pallet status (complete / open)".
- [ ] Column matching (`importer.py:77-129, 379-408`): headers are lower-cased, `_ - /` become spaces; each field has a list of accepted names (the full lists are in `_ALIAS_TABLE` plus the engine's `packing.csvio.ALIASES`); exact names win, then names with the unit and brackets stripped; each column is used once.
- [ ] Units are never guessed (`importer.py:488-541`): the unit comes from the user's choice, else from a header that names it (`Length (in)`, `weight_kg`), else from the size cells when one combined size column is used; otherwise the preview reports `needs: ["length_unit"]` / `["weight_unit"]` and no row is read. Length units `in ft cm mm m`; weight units `lb kg`.
- [ ] Unit conflicts: `The size columns name different units (...). All sizes of a file must be in one unit: convert the columns in the file, or choose the unit that is right for all of them.`; `The column headers say the sizes are in X, but Y was chosen. Sizes are read as Y.`; the same pair for weights.
- [ ] One combined size column (`parse_size`, `importer.py:166-228`): accepts `W 33 x D 24 x H 34.5 in`, `48 x 40 x 50`, separators `x × *` or `by`; with labels the height is H and the longer of the other two is the length; three numbers without labels are length, width, height; a unit named in the cell is used for that row; text in brackets becomes a remark (warning `The size cell carries a remark: ...`); problems `is missing`, `names more than one unit`, `has N of 3 dimensions`, `has no recognisable dimensions`, ` (not understood: ...)`. It is used only when length, width and height are not all matched.
- [ ] Missing mapping: `No column is matched to <field>. Choose the column that holds it, or one column that holds the whole size.`
- [ ] Row rules (`importer.py:561-772`):
  - [ ] Numbers are parsed by the engine's `parse_number` (thousands separators, decimal comma); errors `is missing`, `'<text>' is not a number`, `must be greater than 0`, `cannot be less than N`, `must be a whole number`, `'<text>' is not yes or no`.
  - [ ] Quantity is 1 when no quantity column is matched; an empty quantity cell is an error.
  - [ ] A weight that is missing or 0 is stored as unknown, with the warning `Weight is missing: this freight will be planned by size only, and no weight limit can be verified for it.` or `Weight is 0, which is read as not known: planned by size only.`
  - [ ] Freight type words (`_TYPE_WORDS`, e.g. box/case → carton, skid → pallet, pipe/tube/lumber/bundle → long, roll/odd/other → irregular); unknown: `'<text>' is not a supported freight type (carton, pallet, crate, long, appliance, furniture, irregular)`. Without a type, long freight is guessed by its proportions (`packing.csvio.guess_long`), else carton.
  - [ ] Rotation words (`_ROTATION_WORDS`: any/free/all/yes/6 → any; upright/this side up/no/horizontal/2 → upright; fixed/none/do not turn/locked/1 → fixed); unknown: `'<text>' is not a rotation rule (any, upright, fixed)`. An "upright only = yes" column forces upright unless the rotation is fixed (`Marked upright only and 'any' rotation: it is kept upright.`).
  - [ ] Text lengths: SKU 64, name 300, description 2000, destination 120, order number 64, category 120, handling 2000, order line 32, pallet label 64, barcode 64.
  - [ ] Without a SKU the row is imported as `ROW-<row number>` with the warning `No SKU: it is imported as '...'.`; the name falls back to the description, the SKU, then `Row N`.
  - [ ] Packing status words (`_PACKED_WORDS`, `_PACKING_WORDS`); unknown: `'<text>' is not a packing status (Packed or In Packing)`; pallet status: `'<text>' is not a pallet status (complete or open)`.
  - [ ] Packed quantity: from `qty_packed`; else quantity − `qty_remaining`; else the whole quantity when the status says packed or the row names a pallet, else 0. Errors `is more than the quantity ordered (N)`; warnings `Packed (a) and remaining (b) do not add up to the quantity (q). The packed quantity is used.`, `The status says Packed, but a of q are packed. The quantities are used: the rest is In Packing.`
  - [ ] The freight-line rules of section 6.2 are applied to every row (errors and warnings).
  - [ ] Duplicates: `Duplicate record: same SKU, order and destination as row N. Both are imported.`; `SKU X has different dimensions in row N.`
  - [ ] With an order line column, rows sharing order number, order line and SKU are one order line on several pallets: packed quantities add up; more packed than ordered is an error (`Duplicate freight assignment: with this row, N boxes of order X line Y would be packed, but M were ordered. Give the number of boxes on each pallet in a 'Quantity packed' column.`).
- [ ] Row status in the preview: `ok`, `warning`, `error`, or `pending` (while units or mapping are missing); summary counts records, units, valid, invalid, attention, volume, known weight, records without weight, duplicate records (`planner.lines_summary`, `planner.py:412`).
- [ ] Cell corrections: `overrides` by row number and field replace the cell text and the file is analysed again; changing the sheet clears them (`importer.py:443-476`).
- [ ] Commit (`importer.py:831-857`): refused with `Before importing, match the length, width and height columns / choose the unit of the size columns / choose the unit of the weight columns.`, a file-level error, `N row(s) is/are invalid. Correct them, or choose to import the valid rows only.` (unless "skip invalid" is chosen), or `The file has no valid freight rows.` Returns lines, pallets, notes, `import_info` (`filename`, `sheet`, `imported_at`, units, `records`), skipped row numbers and the summary.
- [ ] Pallets from the file (`assemble`, `importer.py:867-940`): labels are compared without case and with single spaces, first spelling kept (note `Pallet label 'a' and 'A' differ only in capitals or spaces: they are taken as one pallet.`); a barcode given for two pallets is kept for the first (note); a row with a pallet but no packed box puts nothing on it (note); pallet status from the column, else inferred as Packed when everything listed on it is packed (note `N pallet(s) was/were taken as complete (Packed) because everything listed on it/them is packed. If a pallet is still being built, set it back to In Packing on the Pallets page.`); contradicting statuses give In Packing (note). At most 60 notes.
- [ ] Bringing the import into the project (`warehouse.merge_import`, `warehouse.py:1025-1108`): mode `replace` (freight, pallets, consolidations and the pallet plan are replaced; refused while a pallet is loaded: `Pallets of this project are recorded as loaded. Import the file as an update, or record the unloading first.`) and mode `update` (rows matching order, order line, SKU and destination update the record and keep its identity, others are added; named pallets get the file's boxes for the listed records; loaded pallets are left alone; over-assignment is refused as a whole with `Duplicate freight assignment: after this update ...`). Result messages `N freight record(s) and M pallet(s) imported.` / `Update imported: N freight record(s) updated, A added, M new pallet(s).`

### 5.8 Template files (`importer.py:947-1045`; API `template_save`)

- [ ] Two kinds (xlsx, csv) in two unit systems (imperial `in`/`lb`, metric `cm`/`kg`).
- [ ] Columns, in order: SKU, Product description, Quantity, Length (unit), Width (unit), Height (unit), Weight (unit), Stackable, Max stacking weight (unit), Max stacking layers, Upright only, Allowed rotations, Fragile, Floor only, Destination, Delivery stop, Priority, Order number, Product category, Freight type, Handling restrictions, Order line, Quantity packed, Pallet label.
- [ ] Four invented example rows (`PAL-4840`, `BOX-M`, `TV-55`, `DRUM-55`); metric values are the imperial ones converted and rounded to 0.1.
- [ ] The workbook has a sheet `Freight` (bold white header on `#1C64D0`, frozen first row, column widths 12–34) and a sheet `Read me` with the explanatory lines of `importer.py:1015-1039`.
- [ ] The CSV is UTF-8 with BOM and CRLF line ends.
- [ ] `template_xlsx` accepts `examples=False` and `extra_rows`; `scripts/make_examples.py:121-138` uses it to write the files in `examples/` (`WarehouseCube-Excel-Template.xlsx`, `WarehouseCube-Excel-Template-metric.xlsx`, `example-freight.xlsx`, `example-freight.csv`, `example-pallet-manifest.xlsx`, `example-pallet-manifest.csv`); the installer and the portable archive carry the template and `example-freight.xlsx` (section 7). The application itself has no "load example" command.

### 5.9 Exports of a box-by-box plan (`src/wcapp/exports.py`; API `export_save`, `print_html`)

- [ ] All exports use the display units passed in (length `in ft cm mm m` with 1 / 2 / 1 / 0 / 2 decimals, weight to 0.1, volume in ft³ for in/ft else m³) (`exports.py:18-58`).
- [ ] Without a plan: `There is no loading plan to export. Optimize the load first.`; selected plans are ordered by load number.
- [ ] Disclaimer on every report: `Planning aid. This report is not a certification of cargo securement, road safety or legal axle weights. The result is the best valid plan found within the search limits, not a proven optimum.` (`exports.py:21`).
- [ ] Orientation words: `As entered`, `Quarter turn on the floor`, `On its side`, `On its end`.
- [ ] CSV (`csv_bytes`): UTF-8 with BOM, CRLF; one row per freight unit with the columns Unit ID, SKU, Description, Status (`Loaded` / `Not loaded`), Truck, Load no., Loading step, X from front, Y from left, Z from floor, Length along truck, Width across, Height, Orientation, Weight, Destination, Delivery stop, Order number, Category, Reason not loaded (`exports.py:139-177`).
- [ ] Excel (`xlsx_bytes`, `exports.py:226-321`), sheets with bold white headers on `#1C64D0` and a frozen first row:
  - [ ] `Optimization summary` (Item / Value): project, report date, application and engine version, the disclaimer; with several loads the number of loads, overall cube utilization and `The number of loads is not the number of vehicles needed.`; per load the rows of `summary_rows` (Validation `PASSED all checks` / `FAILED - do not use this plan`, Cube utilization, Usable / Loaded / Remaining volume, Freight units offered / loaded / not loaded, Loaded weight, Payload utilization, Remaining payload, Weight front half / rear half, Weight left / right, or the `GEOMETRY-ONLY PLAN: ...` line, Trailer length used, Search, Strategy of this plan, Optimization runtime, Result).
  - [ ] `Truck information`: Truck, Dimensions are (`Verified against the equipment` / `Typical preset values - NOT verified` / `Entered by hand - not marked as verified`), Interior length x width x height, Door width x height, Maximum payload (`not set`), Clearance kept free (top / rear), Built-in structures, Axles, Note, and one row per structure with position and size.
  - [ ] `Loaded freight`: Load no., Truck, SKU, Description, Units loaded, Length, Width, Height, Unit weight, Total weight, Volume (m³), Stackable, Rotation, Destination, Order number, Category.
  - [ ] `Unplaced freight`: SKU, Description, Remaining quantity, Dimensions, Weight, Reason.
  - [ ] `Loading sequence`: Load no., Truck, Step, SKU, Description, Size as placed (L x W x H), Weight, Orientation, Position, Instruction, Handling notes and warnings.
  - [ ] `Placement coordinates`: the same columns as the CSV.
  - [ ] `Validation warnings`: Load no., Kind (`Check` / `Warning`), Result / severity (`passed`, `FAILED`, `not verified`), Check / code, Details, Step.
- [ ] PDF (`pdf_bytes`, `exports.py:334-450`): US letter landscape, margins 0.6 in; footer `<project> - WarehouseCubeApp <version>` and `Page N`; title = project name (`Loading plan` when empty); line `Loading report - created <date> with WarehouseCubeApp <version>` and the disclaimer; with several loads a table `All truck loads` (Load, Truck, Cube utilization, Units loaded, Loaded volume, Loaded weight, Validation) and the "number of loads" sentence; per load: heading `Load N: <truck>`, a red `THIS PLAN FAILED VALIDATION. Do not load from it.` when invalid, `Truck information`, `Utilization`, `Trailer view` (the PNG captured from the 3D viewer, scaled to fit 9.4 × 4.6 in; `(The trailer picture could not be read.)` on failure), `Validation and warnings` (checks table; up to 120 warnings), a new page `Loading instructions - load N: <truck>` with the positions sentence and the step table; last page `Freight not loaded` (table, or `Every freight unit is on a truck.`).
- [ ] Printable page (`print_html`, `exports.py:454-507`): landscape, 12 mm margins, Segoe UI 10 pt; project name, `Loading instructions - printed <date> from WarehouseCubeApp <version>.` with the disclaimer; one section per load on its own page: heading, failed-validation line, a summary sentence (inside size, cube utilization, units loaded, loaded weight or `not verified (some weights are not known)`), the trailer picture, up to 40 warnings (not the informational ones), the positions sentence, the step table; then `Freight not loaded`. Printing is started by the interface in a hidden frame (`store.ts:800-820`); failure toast `Printing could not start: ...`.
- [ ] PNG: the current 3D view saved as an image (section 3.7; API `export_save` kind `png` with the picture as a data URL).
- [ ] Positions sentence used in PDF and print: `Positions are measured from the front wall (cab end), from the left wall (left when standing at the doors, looking in) and from the floor.`

### 5.10 Pallet exports (`exports.py:516-807`; API `pallets_export`, `print_pallets`)

- [ ] Disclaimer: `Planning aid. It does not replace approved cargo securement procedures, equipment operating requirements or warehouse safety policies. A plan that fits is not thereby safe. Figures marked estimate, proposed or forecast are not measurements.` (`exports.py:516`).
- [ ] Pallet workbook (`pallets_xlsx_bytes`), sheets:
  - [ ] `Summary`: project, date, application, disclaimer; Boxes on the manifest, Boxes packed, Boxes still in packing, Boxes on pallets, Packed boxes on no pallet, Pallets, Pallets packed, Pallets in packing, Pallets loaded (confirmed), Pallets with an exception, Simulated pallets (not real picking); Consolidations proposed (not carried out), Pallets eliminated if carried out (proposed), Consolidations confirmed, Pallets eliminated (confirmed); with an approved plan: Pallet loading plan (version, mode), Result, Passed the independent checks, Pallets with a position, Confirmed loaded now, Ready pallets still to load, Reserved positions (forecast), Double stacks, Unverified stacks, Floor positions, Floor utilization, Pallet envelope cube and Product cube (actual / loadable now / forecast final), Loaded weight, Trailer length left; else `Pallet loading plan: none approved`.
  - [ ] `Pallets`: Pallet label, Barcode, Packing status, Loading status, Source, Boxes, SKUs, Mixed, Length, Width, Loaded height, Size is, Known box weight, Tare, Gross weight, Weight is, Stackable, Carries on top, Top load is, Destination, Orders, Original pallets, Exception, Note.
  - [ ] `Pallet contents`: Pallet label, Order number, Order line, SKU, Description, Boxes, Box size (L x W x H), Box weight, Destination.
  - [ ] `Freight status`: Order number, Order line, SKU, Description, Quantity ordered, Quantity packed, Quantity remaining, On pallets, Packing status, Destination.
  - [ ] `Box to pallet` (only up to 200,000 boxes): Box id (`<line id>#<n>`), SKU, Order number, Pallet label, Packing status.
  - [ ] With an approved plan: `Pallet loading sequence` (Step, Pallet label, Status, Level `Floor`/`Upper`, Stands on, Carries, Stack check `verified`/`forecast`/`UNVERIFIED`, Position, Outline (L x W x H), Turned `quarter turn`/`as built`, Gross weight, Destination, Boxes, Warnings, Engine note); `Pallets not loaded` (Pallet label, Status, Reason); `Plan versions` (Version, Approved at, Reason, Pallets placed, Stacks, Changes).
  - [ ] `Consolidation transfers`: Plan, Plan status, From pallet, To pallet, SKU (`whole pallet` for a stack), Description (`Set on top and band together; no box is moved`), Boxes, Transferred (`done`).
  - [ ] `Activity`: When, Event (the event log of the load, at most 300 events).
- [ ] Printed loading steps (`pallets_html` with `what = "loading"`): landscape; `<project>: pallet loading steps`, plan version and truck, print stamp, disclaimer; failed-validation line; the statement; `Load in step order. Confirm each pallet by its label before and after loading. Positions are measured from the front wall (cab end) and from the left wall (left when standing at the doors, looking in). Do not load a pallet marked forecast: it is not ready.`; the loading-sequence table without the engine note. Without a plan: `There is no approved pallet loading plan to print.`
- [ ] Printed transfer list (`what = "transfers"`, parameter `id`): `<project>: consolidation transfer list`, plan id and state (`PROPOSED, not approved`, `approved, transfers not confirmed`, `carried out and confirmed`, `rejected`), the statement; table Done (`[  ]`), Move (`Transfer N box(es)` or `Set the whole pallet on top and band the two together`), From pallet, To pallet, SKU, Description (`UNVERIFIED stack` / `verified stack` for stacks); `Resulting pallets` table (Pallet label with ` (new label)`, Boxes, Contents, Proposed height, Gross weight, Original pallets); `Pallets emptied: ...`. Unknown plan: `That consolidation plan is not in the project.`
- [ ] Printed pallet labels (any other `what`, optional `labels`): portrait, one label per page in a 1.5 pt frame: the label in 54 pt bold, a Code 39 barcode of the barcode or the label, the barcode text (16 pt monospace) when there is one, `<destination or "Destination not given"> · <packing status> · N boxes[ · SIMULATED]`, `<size> (<source>) · gross <weight>` or `size not known`, `Consolidated from: ...`, a table SKU / Description / Order / Boxes, and the print stamp. Pallets without boxes are skipped; with nothing to print: `There is no pallet with boxes to print a label for.`
- [ ] Code 39 rule (`_code39_svg`, `exports.py:688-712`): the text is upper-cased; a barcode is drawn only for 1–32 characters out of `0-9 A-Z - . space $ / + %`; no check character; narrow bar 1, wide bar 2.5, quiet zone 10 units each side, 14 mm high; other labels get no barcode and are typed in Loading Mode (scans are matched without case).


## 6. Rules and calculations visible to the user

Everything behind the interface is metric (cm, kg, m³). All messages quoted here are produced by the backend and shown as they are.

### 6.1 Truck rules (`src/wcapp/planner.py:167-291`)

- [ ] Truck fields and defaults (`TRUCK_DEFAULTS`): id, name, preset, verified (false), interior length / width / height, maximum payload, door width / height, top clearance (0), rear clearance (0), front support position, rear axle position, front support limit, rear axle limit, axle count, floor load limit (kg/m²), structures, note.
- [ ] Normalizing: text that is not a number becomes "not entered"; clearances default to 0; a structure's kind defaults to `obstruction`, its position to 0.
- [ ] Problems (`truck_problems`, `planner.py:222-259`), each with the field it belongs to:
  - [ ] `<Interior length|Interior width|Interior height> is missing.` / `... must be greater than 0.`
  - [ ] `<Maximum payload|Door width|Door height|Front support limit|Rear axle limit|Floor load limit> must be greater than 0 (leave it empty if it is not known).`
  - [ ] `The door cannot be wider than the inside of the truck.` / `The door cannot be higher than the inside of the truck.`
  - [ ] `Top clearance must be 0 or more and less than the interior height.` / `Rear clearance must be 0 or more and less than the interior length.`
  - [ ] `Give both support positions, or neither: the load on each end is estimated from the two.`
  - [ ] `The rear axle position must be further from the front wall than the front support.`
  - [ ] Structure problems: `<name>: every measurement is needed.` and the engine's own checks that a structure is a box inside the loadable space (`packing.optimizer.check_obstacles`).
- [ ] Loadable space (`effective_truck`, `planner.py:262-291`): length less the rear clearance (coordinates still start at the front wall), height less the top clearance; no payload limit means unlimited.
- [ ] Structure kinds (`STRUCTURE_KINDS`, `planner.py:38-46`): Wheel well, Refrigeration unit, Beam, Shelf, Raised floor, Other obstruction, Area to keep clear. A structure can bear load (with an optional maximum load) and can be a floor (deck); "Area to keep clear" is not solid (nothing may be placed in it, but it is not a body).

### 6.2 Freight rules (`planner.py:295-466`)

- [ ] Freight fields and defaults (`LINE_DEFAULTS`): sku, name, description, length / width / height, weight (unknown), quantity 1, freight type `carton`, rotation `any`, allowed sides up (none), stackable (yes), maximum stacking layers, maximum supported weight, maximum stacking height, fragile (no), floor only (no), priority 0, destination, delivery stop, order number, category, handling, source row, order line, quantity packed 0.
- [ ] A weight of 0 is stored as unknown; the packed quantity is clamped to 0…quantity; identifiers are `f-` + 10 hex digits.
- [ ] Freight types (`website_presets.py:59-75`): carton, pallet, crate, long, appliance, furniture, irregular, each with a label, description and default handling values that the freight table applies when the type is chosen.
- [ ] Rotation rules: `any` (any side up; optionally limited to chosen sides up with `allowed_up`), `upright` (may be turned on the floor), `fixed` (as entered) (`checks.py:29-39`).
- [ ] Problems (`line_problems`, `planner.py:353-405`):
  - [ ] Errors: `<Length|Width|Height> is missing.`; `... must be greater than 0.`; `... is more than 30 m. Check the unit of measure.`; `Quantity is missing.`; `Quantity must be a whole number, 0 or more.`; `Quantity is more than 100,000.`; `Weight cannot be negative.`; `Weight per unit is more than 100 tonnes. Check the unit of measure.`; `'<x>' is not a supported freight type.`; `'<x>' is not a rotation rule (any, upright, fixed).`; `Maximum stacking layers must be a whole number, 1 or more.`; `Maximum supported weight cannot be negative.`; `Maximum stacking height is lower than the freight itself.`; `Delivery stop must be a whole number, 1 or more.`; `Priority must be a whole number.`
  - [ ] Warnings: `Quantity is 0: nothing of this freight will be loaded.`; `Weight is not known: this freight is planned by size only.`; `Marked not stackable, so the stacking layers are ignored.`; `Marked not stackable, so the supported weight is ignored.`
- [ ] Freight with an error is left out of an optimization with the reason "missing information"; duplicates are records with the same SKU, order number, destination and delivery stop (`duplicate_key`).
- [ ] Freight summary (`lines_summary`): records, units, valid, invalid, needing attention, volume and known weight of the valid records, records without weight, duplicate records.

### 6.3 Optimization settings (`planner.py:49-163`)

- [ ] Search modes (`SEARCH_MODES`): `Quick` (2 s: `A valid loading plan in a few seconds. Tries the most promising loading strategies only.`), `Balanced` (10 s: `Tries every loading strategy of the chosen objective and keeps the best valid plan.`), `Maximum Cube` (60 s: `Uses a larger time budget: every strategy, then the strategies of the other objectives and repeated runs with the freight in different orders. Keeps the highest valid cube utilization.`).
- [ ] Objectives (`OBJECTIVES`, from `website_presets.MODES`): `max_volume` first, labelled `Maximum cube (volume)`, then `min_length`, `max_items`, `balanced`, `weight_balance` with the labels and descriptions of `website_presets.py`.
- [ ] Defaults (`DEFAULT_SETTINGS`): mode balanced, no own time limit, objective max_volume, supported share of the base 75 %, centred support required, loading access enforced, reach limit 60 cm, heavy-on-light ratio 1.5, keep orders together off, delivery-stop order off, no stacking rules, planning single, automatic allocation off, at most 20 trucks.
- [ ] Limits and refusals (`normalize_settings`): `Unknown optimization mode '<x>'.`; `Unknown objective '<x>'.`; time limit 0.2…1800 s (`The time limit must be between 0.2 and 1800 seconds.`); support 50…100 % (`The supported share of the base must be between 50% and 100%.`); `The reach limit cannot be negative.`; `The heavy-on-light ratio must be positive.`; `Planning is 'single' or 'multi'.`; maximum trucks clamped to 1…200; `A number was expected.`; `'<x>' is not a number.`
- [ ] Stacking-compatibility rules: pairs (lower category, upper category, allowed) given to the engine as a matrix.
- [ ] Keep orders together: freight of one order number is one group (`Order <number>`); a group that does not fit whole is left out with the reason "group".
- [ ] Maximum Cube stages (`plan_stages`, `planner.py:747-762`): 40 % of the time on the chosen objective, 30 % shared by the four other objectives, 30 % on repeated runs with the freight list shuffled (fixed random seed 20240601, at most 200 rounds); the search stops early once everything is loaded (objectives max_volume and max_items).
- [ ] Every candidate is re-checked from its coordinates; only a plan that passes becomes the result; rejected candidates are counted in the note `N candidate plan(s) were discarded because they did not pass the re-check.`; if nothing passes: an empty plan and the note `No candidate plan passed the checks.`
- [ ] One optimization handles at most 50,000 units: `This freight list has N units. One optimization handles up to 50,000.` (`jobs.py:45-46`).
- [ ] Several trucks, automatic allocation, per-truck progress stages and cancelling are described in sections 2.1 and 4.3.

### 6.4 The plan and its figures (`planner.py:522-716`)

- [ ] Placement fields: step, line, unit, unit id `<line id>#<n>`, position x / y / z (from the front wall, the left wall, the floor), size as placed, turn (`none`, `spun`, `side`, `end`), supported share, what it stands on, access (`clear`, `blocked`, `unchecked`), reach, load above, flags, locked, instruction text (and the same with inches), instruction parts (where / front / side), notes.
- [ ] Instruction wording (`src/packing/instructions.py:24-60`): `Load <name> (<id>, #<n>).` / `Place it <where>, <from the front>, <from the side>.` / `Turn it so it is` or `It is` followed by the size.
- [ ] Handling notes (`instructions.py:62-80`): `Fragile: handle with care.`, `Nothing goes on top of it.`, `Keep it upright.`, `Do not turn it.`, `Odd shape: the plan uses its outer box.`, `Tall stack: secure it so it cannot tip.`, `Out of normal reach by N cm: use a step or a second person.`, `Earlier freight is in the way of this spot.`, and `Handling: <the line's handling text>`.
- [ ] Summary figures: cube utilization (loaded volume ÷ usable volume), usable / loaded / remaining volume, units offered / loaded / not loaded, weight status (`known`, `partial`, `unknown`) and number of units of unknown weight, loaded weight, payload utilization and remaining payload (only when all weights are known and a payload is set), front / rear and left / right weight shares, axle estimate (when both support positions are given), load length and length left at the doors, free floor area, runtime, strategy, mode, objective, strategies run / total, geometry-only flag, tip-risk units, loading time estimate, result statement.
- [ ] Result statements: `Best valid plan found within the <mode> search (N.N s, K strategy runs[, M not reached in time]). A heuristic result, not a proven optimum.`; `This plan did NOT pass the independent checks and must not be used.`; `Arranged by hand. Every check passed.` / `Arranged by hand. It does NOT pass the checks: see the failed checks before using it.`
- [ ] Validation checks shown (`_CHECKS`, `planner.py:485-500`): `Inside the trailer and through the door`, `No overlapping freight`, `Supported, nothing floating`, `Stacking restrictions`, `Allowed orientations`, `Payload and stacking weight`, `Every unit assigned once`, `Clear of built-in structures`, `Loading sequence is accessible`, `Grouping and compatibility rules`, and `Other rules` for anything else.
- [ ] Notes on checks that do not apply: `Not verified: N loaded unit(s) has/have no known weight.`; `No payload limit is set for this truck: stacking weight was checked, payload was not.`; `Not enforced: the loading-access rule is switched off.`; `No grouping or compatibility rule is switched on.`; `This truck has no built-in structures.`
- [ ] Two independent checkers: the engine's own (`src/packing/verify.py`) and a second one with no shared code (`src/wcapp/checks.py`, tolerance 0.001 cm, codes starting `app_`): inside the loadable space, no overlap, clear of structures, an allowed orientation, floor-only freight on the floor, no unit twice and counts adding up, payload.
- [ ] Reasons for freight not loaded (`UNPLACED_REASONS`, `planner.py:71-88`): space, floor_space, size, orientation, door, payload, time, group, segregation, zone, equipment, set, manual, missing_info, not_planned, no_truck, each with the sentence quoted there; `size` becomes `orientation` when some turn would fit, `space` becomes `floor_space` for floor-only or non-stackable freight (`refine_reason`).
- [ ] Adjusting by hand (`check_plan`, `planner.py:903-961`): nothing is moved by the backend; the plan is re-measured and re-checked, marked `edited`, strategy `manual`, note `Adjusted by hand.`; units taken off get the reason `manual`. Refusals: `This plan contains freight that cannot be planned. Optimize again.`, `Placement N is incomplete.`, `Placement N refers to freight that is not on this plan.`, `Placement N has no size.`
- [ ] Orientations offered for a unit (`orientations`): every allowed size with its turn; `That freight is not on this plan.`
- [ ] A plan is out of date when the fingerprint of trucks, freight (without description, handling, source row, name, order line, packed quantity) and settings differs from the one stored with it (`input_hash`, `planner.py:469-481`).

### 6.5 Warnings on a plan (`planner.py:617-658`)

- [ ] Every failed check as a danger warning (first 200; `...and N more failed checks.`).
- [ ] `N loaded unit(s) has/have no known weight. This is a geometry-only plan: payload, stacking weight, axle and balance figures are NOT verified (the weights shown cover only the other M units; the real load is heavier).`
- [ ] `Truck dimensions are typical preset values, not measured. Verify them against the actual equipment before loading.` (preset trucks) / `Truck dimensions have not been marked as verified against the actual equipment.`
- [ ] The engine's weight warnings (balance, axle, floor load) when all weights are known.
- [ ] `N unit(s) stand(s) in a tall, narrow stack with nothing beside it. Secure such stacks so they cannot tip.`
- [ ] `N step(s) have no clear straight path from the doors. The loading-access rule is switched off, so this arrangement may not be loadable in the order shown.`
- [ ] `N unit(s) are set down beyond normal reach.`
- [ ] `Planning stopped at the time limit before every unit was tried. Raise the time limit or use Maximum Cube to plan the rest.`
- [ ] Order: danger, warning, information.

### 6.6 Packing status and pallets (`src/wcapp/warehouse.py`)

- [ ] Packing status of a line or order: Packed when every box is packed, else In Packing; of a pallet: `in_packing` / `packed` set by the user or the import (`warehouse.py:37-41`).
- [ ] Loading status of a pallet (`loading_status`, `warehouse.py:374-381`): Exception (an exception is recorded) → Loaded (confirmed) → Not Ready (not packed, empty) → Assigned (it has a step on the approved plan and is not a forecast) → Ready to Load.
- [ ] Exception reasons (`EXCEPTIONS`): `Freight is damaged`, `Freight is missing`, `On hold`, `Other problem`; note up to 500 characters.
- [ ] Pallet sources: imported, manual, generated, consolidated, simulated.
- [ ] Labels: compared without case and extra blanks; at most 64 characters; generated labels `PLT-001`, `PLT-002`… (`SIM-…` for simulated, `FUT-…` for forecast pallets of a plan).
- [ ] Pallet type defaults (`PALLET_SETTINGS`, `warehouse.py:71-80`): 121.92 × 101.6 cm (48 × 40 in), deck 15.24 cm, tare not entered, maximum loaded height 182.88 cm, maximum gross not entered, overhang 0 (clamped 0…15 cm), stack mode `auto`, clearance above a stack 5 cm, stack weight ratio 1.0, unverified stacks not allowed, stack only one destination, minimum top coverage 0.8 (clamped 0.5…1), mixed destinations not allowed, orders not kept separate, no separation rules, equipment limits not entered, strategy `stack_pallets`, no volume goal. Invalid values fall back to the defaults (`normalize_settings`, `warehouse.py:125-155`).
- [ ] Settings without a control in the interface: overhang, stack weight ratio, minimum top coverage, separation rules (they keep their defaults unless a project file carries other values).
- [ ] A pallet's size is, in this order: measured (all three measured), the confirmed arrangement (with a measured height when given), an estimate from the contents (with a measured height: "height measured"), the bare pallet when empty, else not known (`view`, `warehouse.py:436-449`).
- [ ] Gross weight: the weighed value; else box weights + tare when every box weight and the tare are known; else not known with the note `Gross weight not known: N box(es) has/have no known weight and the pallet's own (tare) weight is not entered.`
- [ ] Flags: over height (above the maximum loaded height), over weight (above the maximum gross weight), mixed (more than one SKU), "more expected" (unpacked boxes of its lines while in packing).
- [ ] Bookkeeping rule checked after every action (`account`, `warehouse.py:551-577`): for each line boxes on pallets ≤ boxes packed ≤ boxes ordered; labels unique; pallets name real lines; an empty pallet holds nothing. A change that would break it is refused: `That change was not made because it would break the freight count: ...` / `... because it would change the number of boxes.`
- [ ] Limits: 2,000 pallets per project (`A project holds up to 2,000 pallets.`), 30 plan versions, 300 events.
- [ ] Actions and their rules (`warehouse.py:682-988`; all refuse while the pallet is loaded with `Pallet X is recorded as loaded on the trailer. Confirm that it was unloaded before <doing that>.`):
  - [ ] `set_packed` (`line_ids`, `qty` or `status`): `The packed quantity must be a whole number.`; `<sku>: the packed quantity must be between 0 and N.`; `<sku>: N boxes are on pallets, so at least that many are packed. Take boxes off the pallets first.`; marking In Packing keeps boxes on pallets as packed; answer `N freight record(s) updated.`
  - [ ] `order_status` (`orders`, `status`): `Choose at least one order.`; `The packing status is Packed or In Packing.`
  - [ ] `pallet_create` (`label`, `barcode`, `note`): `Pallet label X already exists. Every physical pallet needs its own label.`; `Barcode X already belongs to another pallet.`; answer `Pallet X created.`
  - [ ] `pallet_update` (`label`, `patch` of label, barcode, packing_status, base, measured, stackable, may_top, max_top_load_kg, destination, note): `A pallet needs a label.`; `Pallet X is empty: there is nothing to mark as packed.`; reopening a loaded pallet is refused.
  - [ ] `pallet_status` (`labels`, `status`): empty pallets are not marked packed and loaded pallets are not reopened; answer `N pallet(s) marked Packed.` with ` Left as they were: ...`
  - [ ] `pallet_assign` (`label`, `line_id`, `count`): `Only N box(es) of X is/are not on a pallet yet. A box cannot be on two pallets.`; the packed quantity of the line rises when needed; `The number of boxes must be a whole number, 1 or more.`
  - [ ] `pallet_unassign`: `Pallet X holds N of Y, not M.`; answer `... taken off X. They stay packed, on no pallet.`
  - [ ] `pallet_transfer` (`from`, `to`, `line_id`, `count`): `Choose two different pallets.`; the source is added to the target's "boxes came from".
  - [ ] `pallet_delete`: `Another pallet is recorded as loaded on top of X.`; its boxes stay packed, on no pallet.
  - [ ] `pallet_exception` (`label`, `reason`, `note` or `clear`).
  - [ ] `pallet_unload`: `Pallet X is not recorded as loaded.`; `Y is recorded as standing on X. Record its unloading first.`
  - [ ] `pallet_unstack`: `X is not part of a stack.`; `X is recorded as loaded. Record its unloading first.`
  - [ ] `arrangement` (`label`, `decision` confirm or reject): `There is no proposed arrangement for X.`; `The contents of X changed after the arrangement was proposed. Optimize the pallet again.`; confirming stores the arrangement and clears earlier measurements.
  - [ ] `simulate` (`seed`, optional `fill` 0.2…0.9, default 0.6 of the pallet's room): boxes on no pallet are shuffled per destination (unless mixed destinations are allowed) and put on new `SIM-` pallets marked simulated and packed, each only while it can still be built; boxes that fit on no pallet stay loose; `The random seed must be a whole number.`; `Every box is on a pallet already: there is nothing to simulate.`; answer `Simulated picking (seed N): B boxes on P simulated pallets.` (+ the loose-freight sentence).
  - [ ] `simulate_clear`: removes simulated pallets and takes back the packed quantities they raised; `A simulated pallet is recorded as loaded. Record its unloading first.`
  - [ ] `settings` (`patch`), `load_mode` (`mode`, `reserve`).
  - [ ] Unknown type: `That action is not known.`

### 6.7 Arranging one pallet and what it can carry (`src/wcapp/palletize.py`)

- [ ] `optimize_pallet` (`palletize.py:375-425`): refuses empty and loaded pallets (`Pallet X is empty.`, `Pallet X is loaded on the trailer and cannot be rearranged.`); looks for the lowest arrangement of exactly the pallet's boxes within its limits (about 1 s plus 10 lowering rounds of 0.6 s); `No arrangement of X was found that holds all N boxes within the pallet's limits: this heuristic needs M pallets. ... Check the maximum pallet height and weight, ...`; `The arrangement that was found did not pass the checks: ...`; answer `Proposed arrangement for X: L layers, H cm high (D cm lower than the pallet is now / no lower ... / D cm higher ...). A heuristic result, not a proven optimum.`
- [ ] A proposal is only a proposal until confirmed (section 2.10); it is stale when the contents, the pallet base or the separation rules changed (`contents_key`, `warehouse.py:360-371`).
- [ ] Arrangement checks (`recheck`, `palletize.py:217-255`): `A box of the arrangement is not in the freight list.`, `X is turned in a way its handling rules do not allow.`, `X reaches outside the pallet's permitted space.`, `The arrangement does not hold exactly the boxes of the pallet.`, `Two boxes of the arrangement overlap.`, `A box of the arrangement rests on nothing.`, `The pallet is heavier than its maximum gross weight.`, `The engine's checker did not accept this arrangement.`
- [ ] Notes: `Weight NOT validated: no weight is known for ...`, `The pallet's own (tare) weight is not entered, so the gross weight is not known.`, `Load bearing NOT verified for ...`
- [ ] Arrangement figures: boxes, height, product volume, footprint / outline / room / height utilization, layers, top coverage, known weight, boxes of unknown weight, gross weight (`measure`, `palletize.py:153-185`).
- [ ] Estimates are recomputed when contents change (`refresh`, `palletize.py:336-372`); an estimate that does not fit one pallet reports the number of pallets needed.
- [ ] What a pallet carries on top (`stack_capacity`, `palletize.py:491-531`), in order: marked "nothing on top" → no (`Marked: nothing may be stacked on this pallet.`); holds non-stackable freight → no; holds fragile freight without a rating → no; empty → no; a value entered for the pallet → verified (`Entered for this pallet.`); from a confirmed arrangement and the boxes' ratings → verified; from a proposal or estimate → unverified (`Worked out from an arrangement nobody has confirmed: enter what this pallet can carry, or confirm how it is built.`); otherwise unverified (`No load-bearing information: enter what this pallet can carry on top.`).
- [ ] Derived capacity (`derived_capacity`, `palletize.py:431-488`): the upper pallet rests on the boxes whose tops are within 2.5 cm of the highest point, in proportion to their area, and the load passes down through what each box stands on; every box must stay within its maximum supported weight. Reasons: `The top of the pallet is not level: only P% of the deck area is at full height (Q% is needed to set a pallet on it).`, `X is marked not stackable and would carry the upper pallet.`, `X is fragile and would carry the upper pallet.`, `No maximum supported weight is given for X.`, `A box weight on this pallet is not known.`, `From the boxes' maximum supported weights and the arrangement.`
- [ ] Partial top layers as bearers (`bears_evenly`, `palletize.py:78-104`): a top that covers less than the required share still carries a pallet when its boxes cover at least 45 % of the deck and leave no unsupported strip wider than 25 cm.

### 6.8 Consolidation (`palletize.py:535-1221`)

- [ ] Strategies (`STRATEGIES`, `warehouse.py:52-66`), with their descriptions: `Stack Whole Pallets` (default), `Balanced`, `Minimum Pallets`, `Maximum Pallet Utilization`, `Minimum Handling`, `Best Trailer Fit`.
- [ ] A pallet cannot take part when (`eligible`, `palletize.py:541-555`): `it is empty`, `it is loaded on the trailer (record its unloading first)`, `it is marked as an exception`, `it is part of a stack of two pallets (take the stack apart first)`, `it is part of a consolidation that was approved and is not finished`.
- [ ] Refusals of a request (`consolidate`, `palletize.py:771-911`): `That consolidation strategy is not known.`; `These pallets cannot be consolidated. ...`; `Choose at least two pallets that hold boxes and are not loaded.`; `The chosen pallets are of different pallet types. Consolidate pallets of one type at a time.`; `The target number of pallets must be a whole number.` / `... must be 1 or more.`; `Some boxes (...) fit on no pallet of this type within its limits, so these pallets ...`; `No consolidation of these pallets passed the checks.`
- [ ] Grouping: boxes of different destinations stay on different pallets unless mixed destinations are allowed; with "keep orders separate" each order has its own pallets (`_group_of`).
- [ ] Box-moving plans: several candidate approaches are built, checked and compared (the comparison table of section 2.11); the strategy decides the ranking; Best Trailer Fit tries each result in the selected truck (`No usable truck is selected, so the Balanced ranking was used instead of Best Trailer Fit.`); hand-work estimate 35 seconds per moved box (`SECONDS_PER_BOX`), shown as an assumption.
- [ ] Target notes: `A target of N pallet(s) was not reached: the fewest pallets ...`, `No arrangement on exactly N pallets was found; the closest has M.`, `The target (N) is not lower than the number of pallets chosen (M).`
- [ ] Other notes: `Heights of the original pallets are estimates where nobody measured them.`, `No change is proposed: no consolidation of these pallets was better under the chosen strategy.`, `The trailer fit was not evaluated: ...`, `Weight NOT validated: the gross weight of at least one of these pallets is not known.`
- [ ] Stacking plans (`_stack_plan`, `palletize.py:682-768`): whole pallets are set on each other in pairs that pass the stacking checks of section 6.9, two high; no box moves; figures: stacks, floor positions before / after, lifts; notes `Heights of the pallets are estimates where nobody measured them.`, `N pallet(s) stay(s) on the floor by ...`, `No change is proposed: no two of these pallets may be stacked. Enter the pallet's own weight ...`, `N stack(s) is/are UNVERIFIED: a weight or a load-bearing ...`
- [ ] Restrictions listed per resulting pallet (`_restrictions`): `Holds freight marked not stackable: nothing on top`, `Holds fragile freight`, `Holds freight that must stay upright`, `Weight not known for some boxes`, `No supported-weight rating for some boxes: stacking on this pallet is unverified`.
- [ ] Life of a plan: proposed → approved → confirmed, or rejected. A new proposal replaces an open proposal.
  - [ ] `consolidation_decide` (`id`, `decision`): `This consolidation was already carried out and confirmed.`; `Only a proposed consolidation can be approved.`; `This plan did not pass the checks and cannot be approved.`; stale plans (`Pallet X no longer exists.`, `The contents of X changed after this plan was made.`, `Pallet X cannot be consolidated now: ...`) + ` Make a new consolidation plan.`; answers `Consolidation approved. Move the boxes as listed, then confirm the transfers. Pallet records change only ...` / `The consolidation plan was rejected. No pallet was changed.`
  - [ ] `transfer_done` (`id`, `index` or all, `done`): `Approve the consolidation before ticking off transfers.`; `That transfer is not on the list.`
  - [ ] `consolidation_confirm` (`id`): `Only an approved consolidation can be confirmed.`; `N transfer(s) is/are not ticked off yet. ...`; stale: `... The plan can no longer be applied: reject it and make a new one.`; `The transfers were not applied: the box count would not match.`; on success boxes move, emptied pallets stay in the records as empty, new pallets are created with source "consolidated", each changed pallet records where its boxes came from, loses its measurements and confirmed arrangement and carries the plan's arrangement as a proposal (to be confirmed in Pallets), is Packed only when every source pallet was Packed, and takes a source's destination when it has none; emptied pallets become empty and In Packing; stack plans record "stands on" for each upper pallet; answers `Transfers confirmed. N pallets hold the freight now...` / `Stacks confirmed. N pallet(s) stand(s) on another now; ...`
  - [ ] `consolidation_delete` (`id`): `Reject the approved consolidation before removing it.`; `The consolidation plan was removed from the list.`; `That consolidation plan is no longer in the project.`

### 6.9 Planning the trailer from pallets (`src/wcapp/loadplan.py`)

- [ ] Modes: `Plan by Truck` (every pallet with boxes, plus forecast pallets for freight that is on no pallet yet; unfinished pallets get reserved, forecast positions), `Plan by Packed Status` (only packed pallets; with "reserve space" the rest is fitted behind them as a forecast) (`collect`, `loadplan.py:235-289`).
- [ ] Unit kinds: loaded (fixed where it stands), ready, in packing (forecast), future pallet `FUT-nnn` (forecast, built by estimate from boxes on no pallet), loose freight (fits on no pallet; planned by its own size on the floor), consolidated pallet (as it will be after an approved consolidation).
- [ ] Pallets left out, with the reason (`loadplan.py:235-289`): `It is part of an approved consolidation that is not ...`, `It is loaded on another truck.`, `Exception: <reason> (<note>).`, `Its size is not known: measure it, or correct the ...`, `It is heavier than the handling equipment's limit.`
- [ ] Refusals (`make_plan`, `loadplan.py:686-703`): `Every packed pallet is part of an approved consolidation that is not carried out ...`, `No pallet is packed and ready to load yet. Plan by Packed Status only uses ...`, `There is nothing to plan: no pallet holds boxes yet. Import pallet assignments or ...`; a truck is needed (`active_truck`).
- [ ] Stack modes (`STACK_MODES`, `warehouse.py:45-51`): `Single Stack Only`, `Double Stack Allowed`, `Automatic Stack Selection`, with their descriptions. Stacks are two pallets high.
- [ ] May one pallet stand on another (`pair_check`, `loadplan.py:296-358`) — every failed check is listed:
  - [ ] `Both are already loaded.`
  - [ ] `X is marked: never on top of another pallet.`
  - [ ] Footprint: the upper pallet, as built or a quarter turned, may exceed the lower by at most 2.5 cm (`X is larger than the top of Y: it would not be fully supported.`).
  - [ ] Height: both heights ≤ usable height (under door and roof) less the clearance above a stack (`Together they are N cm high; M cm fits under the door and roof with the loading clearance.`).
  - [ ] `The handling equipment cannot lift a pallet that high.` (lower pallet higher than the equipment's lift height).
  - [ ] `Y carries nothing on top: <reason>`; `X weighs N kg; Y carries M kg.`
  - [ ] Heavier below: upper gross ≤ stack weight ratio × lower gross (`X is heavier than Y allows (the heavier pallet goes below).`).
  - [ ] `They go to different destinations.` (when "stack only one destination" is on).
  - [ ] `A stacking rule forbids <category> on <category>.`
  - [ ] Missing information: `The gross weight of X is not known.`, `What Y can carry is not known: ...`, `What Y can carry rests on an arrangement nobody confirmed.`
  - [ ] Result: verified (capacity verified and both pallets real), forecast (a pallet that is not finished is involved), unverified (information missing). Unverified stacks are used only when "Allow unverified stacks" is on, and are marked UNVERIFIED everywhere.
- [ ] Search settings (`plan_settings`, `loadplan.py:399-407`): the box engine with mode Balanced, a time of 1 s / 2.5 s / 6 s for Quick / Balanced / Maximum Cube (or the project's own time limit, at most 20 s), single truck, no order grouping, no reach limit, no category rules, heavy-on-light ratio = the stack weight ratio.
- [ ] Loaded pallets keep their recorded places in every replan; a banded stack is planned and loaded as one unit.
- [ ] Unit warnings (`loadplan.py:770-795`): `Gross weight not known: weight limits are not verified for this pallet.`, `Loose freight, not on a pallet: <sku> <name>. It fits on no ...`, `After consolidation: this pallet does not exist yet. Carry out and confirm the ...`, `Its size is an estimate: measure the finished pallet.`, `By estimate its boxes do not fit on one pallet: the outline is the tallest permitted pallet.`, `Forecast stack: confirm the stacking checks when both pallets are built.`, `Still in packing: N more box(es) of its orders are not packed yet.`, `Banded to Y before loading: the two go in as one stack.`, `Carries X, banded to it before loading: the two go in as one stack.`, and `As recorded on the trailer: ...` for faults of loaded pallets.
- [ ] Statement (`loadplan.py:841-875`): `Best valid pallet layout found in N.N s: A of B pallets, D of them in S double stack(s)[, and L of M pieces of loose freight that fit on no pallet] ...`; with a volume goal ` Volume goal G cu ft of freight a truck: this plan carries P cu ft (R% of the goal[, S cu ft short]). All freight of this plan is F cu ft: T.TT truckloads at the goal.` (always in cubic feet); loose freight stacked on loose freight; ` It contains N UNVERIFIED stack(s): not a validated double-stack arrangement.`; banded stacks; ` Consolidated pallets are shown as they will be after the approved transfers: confirm the ...`; ` Positions of pallets that are not finished are forecasts, not confirmed placements.`; failed: `This layout did NOT pass the independent checks and must not be used.`
- [ ] Figures (`metrics`, `loadplan.py:879-936`; fields in `frontend/src/types.ts:433-446`): planned / placed / unplaced / loaded / ready pallets, reserved positions, stacks (double, unverified, forecast), floor positions and floor utilization, pallet-outline cube, product cube, product volume and boxes each as actual / loadable now / forecast final, reserved and remaining volume, load length and length left, payload utilization, loaded weight and weight status, front / rear and left / right balance, excluded pallets, the volume goal block (goal, planned, reached, short, all freight, trucks at the goal, met).
- [ ] Volume goal: freight volume (boxes only) a truck is meant to carry; it is compared with the plan and never limits it.
- [ ] Comparison with the approved plan (`diff`, `loadplan.py:938-970`): `First plan for this load.`; per pallet `New in the plan[ (no room for it)]`, `No longer has a place`, `Has a place now`, `Now on top of X` / `Now on the floor`, `Different position[ and turned]`, `Step A becomes step B`, `No longer in the plan`; summary `No pallet changes position.` / `N pallet(s) change.`
- [ ] Approval (`a_load_decide`, `loadplan.py:1111-1130`): `There is no new plan waiting for approval.`; `Approve or reject the plan.`; `This plan did not pass the independent checks and cannot be approved.`; versions are numbered 1, 2, …; default reason `First plan` / `Replanned` (at most 300 characters); answers `Loading plan version N is approved. Pallets on it are assigned; none is loaded until it is confirmed.`, `The new plan was rejected. The approved plan stays as it was.`, `The plan was rejected.`
- [ ] `load_clear` removes the plan and the pending plan, keeping loaded records (`The loading plan was removed. Recorded loaded pallets are kept.`); no control in the interface calls it.
- [ ] When the approved plan needs review (`review`, `loadplan.py:973-1021`; at most 40 reasons): `The truck of this plan is no longer in the project.`, `The truck was changed.`, `X is not in the plan yet[ (it is ready to load)].`, `X was loaded at a different position than planned.`, `The size of X changed.`, `The weight of X changed.`, `The stacking information of X changed.`, `X became ready to load.`, `The recorded position of X changed.`, `X is no longer available (removed, emptied, or marked as an exception).`, `The freight that is not on pallets yet changed, so the forecast pallets changed.`

### 6.10 Confirming loading (`loadplan.py:1138-1275`)

- [ ] Nothing is marked loaded automatically; `confirm_load` (`label`, optional `actual` = `{x_cm, y_cm, rotated, on}`) records one pallet.
- [ ] Refusals: `X is already recorded as loaded.`; `X is marked as an exception. Clear the exception before loading it.`; `X is still in packing. Only a completed pallet can be loaded: mark it as Packed first.`; `The approved plan is for another truck. Select that truck, or make a new plan.`; `The plan shows X as it will be after an approved consolidation, and the transfers are not confirmed. Confirm the consolidation first, then plan again.`
- [ ] As planned: `There is no approved loading plan. Make and approve a plan, or record where the pallet was actually put.`; `X has no position on the approved plan. Make a new plan, or record where it was actually put.`; `The size of X changed after the plan was made. Replan before loading it.` (more than 0.5 cm); out of order: `X is step N of the plan, and the next step is M: <Y is not ready yet | Y comes first>. Loading out of order can block positions further in. Load in order, replan with what is ready, or record where the pallet was actually put.`; `X goes on top of Y, which is not loaded yet.`; position faults + ` Replan before loading this pallet.`; answer `X is confirmed as loaded (step N).`
- [ ] Actual position: `The size of X is not known. Measure it first.`; `Give the distance from the front wall and from the left wall.`; `Y is not recorded as loaded, so nothing can be recorded on top of it.`; `Another pallet is already recorded on top of Y.`; position faults + ` Check the measurements: a pallet cannot be recorded there.`; answer `X is recorded where it was actually put. Review the rest of the plan.`
- [ ] Position faults (`_geometry_problems`): `That position reaches outside the trailer.`, `That position overlaps Y, which is recorded as loaded there.`, `That position reaches into <structure>.`
- [ ] Banded stacks: confirming either pallet confirms both, the lower first, as one move (`X with Y banded on top is confirmed as loaded: one stack.`); refusals `The plan shows X banded in one stack with Y, and that stack is not confirmed as built. Confirm the stacks in Consolidation first, or make a new plan.` and `Y is banded on top of X, but the approved plan does not show them as one stack. Make a new plan first.`
- [ ] Each confirmation, unloading, unstacking and approval is written to the event log (shown in the workbook's `Activity` sheet).

### 6.11 Disclaimers and standing texts

- [ ] Pallet screens: the safety note (`frontend/src/components/wh/shared.tsx:74-81`).
- [ ] Box-plan reports: `exports.py:21` (`DISCLAIMER`). Pallet reports: `exports.py:516` (`PALLET_DISCLAIMER`).
- [ ] Every result says it is heuristic: `A heuristic result, not a proven optimum.` (`planner.py:698, 897`; `palletize.py:422`; `Pallets.tsx` proposal card).
- [ ] Preset trucks: typical values, not verified (`planner.py:633-637`; export wording `exports.py:78-79`).
- [ ] Geometry-only plans: `planner.py:627-632`, `exports.py:118-120`.
- [ ] `The number of loads is not the number of vehicles needed.` (`exports.py:256, 389`).
- [ ] Loading complete: `Check the securement of the load before the doors are closed.` (`LoadingMode.tsx:167`).
- [ ] README states the same limits of the tool (no securement, axle-weight or legal certification) and that no licence has been chosen for the code (`README.md`).

### 6.12 Limits in one place

- [ ] Import: 60 MB file, 300 MB unzipped, 20,000 rows per sheet, 2,000 preview rows, 500 preview issues (`importer.py:30-34`).
- [ ] Freight: dimension up to 3,000 cm, unit weight up to 100,000 kg, 100,000 units per line, 50,000 units per optimization (`planner.py:304-307`).
- [ ] Optimization: time limit 0.2…1,800 s; 1…200 trucks (default 20); supported share 50…100 % (`planner.py:109-140`).
- [ ] Project: 200 MiB file, name 200 characters, 10 recent files (`storage.py:26-29`).
- [ ] Pallets: 2,000 per project, label 64 characters, 30 plan versions, 300 events, stacks two high (`warehouse.py:91-93`).
- [ ] Interface lists: Freight section 400 rows (`FreightStatus.tsx`), other caps noted with each list in section 2.
- [ ] The backend reports `limits` (`max_units`, `max_import_rows`, `max_time_limit_s`) in `bootstrap` (`api.py:138`).


## 7. Build and distribution of the original

### 7.1 Build script (`scripts/build.ps1`)

- [ ] Usage: `powershell -ExecutionPolicy Bypass -File scripts\build.ps1 [-Python path] [-SkipFrontend] [-SkipTests]`; uses `.venv\Scripts\python.exe` when present, else `python` (`build.ps1:10-28`).
- [ ] Reads the version from `src/wcapp/__init__.py` (`__version__ = "1.1.1"`) and prints `WarehouseCubeApp <version>` (`build.ps1:35-36`).
- [ ] Step "Engine copy is unmodified": `scripts\sync_engine.py --check` (every engine file must match the SHA-256 in `src/packing/ENGINE_SOURCE.json`) (`build.ps1:38`).
- [ ] Step "Backend tests": `pytest tests -q` unless `-SkipTests` (`build.ps1:39-41`).
- [ ] Interface: `npm ci`, `npm test` (unless `-SkipTests`), `npm run build`, unless `-SkipFrontend`; the build fails when `frontend\dist\index.html` is missing (`build.ps1:42-50`).
- [ ] Step "Example files": `scripts\make_examples.py` regenerates the files in `examples/` (`build.ps1:52`).
- [ ] Packages twice with PyInstaller from `packaging\WarehouseCubeApp.spec`: the folder build (`dist\WarehouseCubeApp\`) and, with `WCAPP_ONEFILE=1`, the single file (`dist\onefile\WarehouseCubeApp.exe`) (`build.ps1:53-58`).
- [ ] Checks that the folder build contains `ui\index.html`, `icon.ico`, `webview`, `pythonnet`, `clr_loader` (`build.ps1:60-65`).
- [ ] Runs each executable with `--self-test <file>`, prints every step as `[ok]` / `[FAILED]`, fails on a non-zero exit code or `ok:false`, and keeps the result as `dist\selftest-<folder>.json` (`build.ps1:67-80`).
- [ ] Release folder `dist\release` receives (`build.ps1:82-108`):
  - [ ] `WarehouseCubeApp.exe` (single-file executable)
  - [ ] `WarehouseCubeApp-Portable.zip` (the folder build plus `examples\WarehouseCube-Excel-Template.xlsx` and `examples\example-freight.xlsx`)
  - [ ] `WarehouseCubeApp-Setup.exe` (Inno Setup 6; skipped with a warning when the compiler is not installed)
  - [ ] `WarehouseCube-Excel-Template.xlsx`
  - [ ] `SHA256SUMS.txt` (lower-case SHA-256, two spaces, file name; sorted by name; LF line ends; UTF-8 without a byte-order mark)

### 7.2 Executable (`packaging/WarehouseCubeApp.spec`, `packaging/entry.py`)

- [ ] Windowed executable named `WarehouseCubeApp`, icon `packaging/icon.ico` (made by `scripts/make_icon.py`), no administrator rights requested, not compressed (`WarehouseCubeApp.spec:52-58`).
- [ ] Version resource: company `WarehouseCube`, description `WarehouseCubeApp - trailer loading optimizer`, product `WarehouseCubeApp`, file and product version from the source (`WarehouseCubeApp.spec:19-38`).
- [ ] Bundles the built interface as `ui/` and the icon; the entry point is `wcapp.app.main` (`WarehouseCubeApp.spec:40-50`, `entry.py`).

### 7.3 Installer (`packaging/installer.iss`)

- [ ] Installs for the current user by default (no administrator rights); "all users" can be chosen in the first dialog (`installer.iss:22-23`).
- [ ] 64-bit Windows 10 or later only (`installer.iss:24-26`).
- [ ] Default folder `{autopf}\WarehouseCubeApp`; Start menu entry `WarehouseCubeApp`; uninstaller entry `WarehouseCubeApp <version>` (`installer.iss:19-31, 54`).
- [ ] Optional task "Create a desktop shortcut" (`installer.iss:45, 55`).
- [ ] Optional task "Open .warehousecube project files with WarehouseCubeApp": registers `.warehousecube` -> `WarehouseCubeApp.Project` ("WarehouseCube project"), icon from the executable, open command `"<app>\WarehouseCubeApp.exe" "%1"` (`installer.iss:46, 57-61`).
- [ ] Installs the folder build plus `examples\WarehouseCube-Excel-Template.xlsx` and `examples\example-freight.xlsx` (`installer.iss:48-51`).
- [ ] Offers "Start WarehouseCubeApp" at the end; closes a running copy on update (`installer.iss:39, 63-64`).

### 7.4 Self-test of the executable (`src/wcapp/app.py` `self_test`, lines 199-325)

`WarehouseCubeApp.exe --self-test OUT.json` runs without a window in a temporary data folder and writes `{ok, app_version, frozen, steps:[{step, ok, detail}]}`; exit code 0 when every step passed, 1 otherwise. Steps, in order:

- [ ] `bootstrap`
- [ ] `interface files are bundled`
- [ ] `read Excel workbook (openpyxl)`: the imperial template is opened through `import_open` and needs nothing further
- [ ] `import freight`: `import_commit` gives exactly 4 records
- [ ] `legacy .xls reader is bundled`
- [ ] `start optimization process`: first preset as "Trailer 1", mode `quick`
- [ ] `optimization finished in the child process`: state `done` with one plan within 120 s
- [ ] `plan passed the independent checks`
- [ ] `save and reopen a project`: the reopened plan is valid
- [ ] `export_pdf`, `export_xlsx`, `export_csv`: each file is larger than 500 bytes
- [ ] `pallets: statuses and totals`: 6 pallets, 48 boxes on pallets
- [ ] `consolidation proposed in the child process`: strategy `min_pallets` on PLT-004..006 eliminates at least one pallet
- [ ] `consolidation confirmed, every box accounted for`: approve, all transfers done, confirm; still 48 boxes on pallets and no accounting problem
- [ ] `pallet loading plan made in the child process`: the pending plan is valid
- [ ] `plan approved and a pallet confirmed as loaded`: step 1 confirmed, 1 pallet loaded
- [ ] `save and reopen a project with pallets`
- [ ] `export_pallets_xlsx`
- [ ] `unexpected error` is recorded when anything throws

### 7.5 Window test (`app.py` `_window_test`, lines 130-169)

- [ ] `WarehouseCubeApp.exe --window-test OUT.json` opens the real window (not maximized), waits up to 60 s for the bridge and the element `[data-testid="optimize-button"]`, checks that a canvas and WebGL exist, opens and closes the native *Save as* dialog, writes the findings (`ready, optimize, canvas, webgl, title, text, save_dialog, webview2, app_version, ok`) and exits 0 or 1.

### 7.6 Continuous build (`.github/workflows/build.yml`)

- [ ] Runs on every push to `main`, pull request, version tag `vX.Y.Z` and manual start; Windows runner, Python 3.13, Node 24, Inno Setup installed when missing (`build.yml:7-52`).
- [ ] Runs `scripts/build.ps1`, requires the installer to exist, runs the window test as an informational step that cannot fail the build, and uploads `dist/release/` and `dist/selftest-*.json` as the artifact `WarehouseCubeApp-windows-x64` (kept 30 days) (`build.yml:58-88`).
- [ ] Release job for a tag: the tag must equal `v` + the source version, be on `main`, and have `docs/release-notes/<tag>.md`; checksums are verified; a GitHub Release titled `WarehouseCubeApp <version>` is published with the release files and those notes (`build.yml:90-132`).

### 7.7 Supporting scripts and tests

- [ ] `scripts/sync_engine.py`: copies the engine from the website repository and writes `ENGINE_SOURCE.json`; `--check` verifies the copy.
- [ ] `scripts/make_golden.py`: records reference engine results into `tests/golden/engine_cases.json`.
- [ ] `scripts/make_examples.py`: writes the example and template files in `examples/`.
- [ ] `scripts/benchmark.py` (results in `docs/benchmarks.md`), `scripts/pallet_scenarios.py` (results in `docs/pallet-scenarios.md`), `scripts/make_icon.py`.
- [ ] Backend tests `tests/*.py` (engine parity, importer, jobs and API, planner, pallets, load plan, storage and exports); interface unit tests `frontend/src/lib/lib.test.ts`; browser tests `frontend/e2e/*.spec.ts` (`flow`, `pallets`, `example`, `desktop`, `perf`) run in Edge against the development server.


## 8. Inconsistencies found in the original

These are not acceptance items. Each needs a decision in the rewrite: copy the behaviour, or do what was evidently meant.

- Approving a "Stack Whole Pallets" consolidation: the `Approve` button is disabled when the plan's `boxes_to_transfer` is 0 (`frontend/src/components/wh/Consolidation.tsx:144`), and a stacking plan always reports 0 (`src/wcapp/palletize.py:759`). So a stacking proposal, the default strategy, cannot be approved from the interface, although the backend accepts the approval and the confirm dialog for stacks exists. The browser test only approves a `min_pallets` plan (`frontend/e2e/pallets.spec.ts:131-146`). Evidently meant: disable only when the plan changes nothing (no transfers at all).
- Panel state is not kept: the interface sends `panels` with the preferences and reads `prefs.panels` at start (`frontend/src/store.ts:176, 216`), but the backend stores only `units`, `theme` and `viewer` (`src/wcapp/storage.py:118-128`).
- Theme: the backend default is `light`, the interface starts from `system`; `system` is accepted when stored, but the toggle only sets light or dark.
- `print_pallets` reads the parameter `id` (`src/wcapp/api.py`), the contract document names it `plan_id` (`docs/api-contract.md`); the interface sends `id`.
- The contract document omits the normalized `truck` / `lines` that `check_truck` / `check_lines` return, shows `app_version` 1.0.0 in its bootstrap example, and does not list the action `pallet_unstack` (`src/wcapp/warehouse.py:872, 985`), which the Pallets screen uses.
- `load_clear` is an action of the backend (`src/wcapp/loadplan.py:1133`) that no control calls.
- Pallet settings without a control: `overhang_cm`, `stack_weight_ratio`, `min_top_coverage`, `separation_rules` (`src/wcapp/warehouse.py:71-80`); the `fill` parameter of `simulate` is never sent.
- Names: the native window is titled `WarehouseCubeApp`, the interface sets the document title to `… – WarehouseCube` and shows the brand `WarehouseCube`. Preset labels differ between `website_presets.py` (`Straight truck (26 ft)`, `Box truck (16 ft)`) and `storage.PRESET_ORDER` (`26 ft box truck`, `16 ft box truck`).
- The volume goal in the plan statement is always written in cubic feet (`src/wcapp/loadplan.py:848-852`), whatever the display units.
- Code with no caller: `website_presets.ROTATIONS`; in `frontend/src/lib/structures.ts` `structureProblems`, `structureVolumeM3`, `StructureDraft`, `withKind` (and its `newStructure`, shadowed by the one in `TruckDialogs.tsx`); `importLengthUnit` and `unitSystem` in `lib/units.ts`; `worldToEngine` and `boxCenter` in `lib/coords.ts`; the `right` view preset has no button; `SceneTheme.label`; the "additive" flag of box picking; the `--sidebar-*` colour variables.
- The import preview table shows at most 11 mapped columns (`frontend/src/components/ImportDialog.tsx:311`).
- Removing a truck or a freight row asks for no confirmation, while deleting a pallet does.
- The README says no licence has been chosen for the code.

