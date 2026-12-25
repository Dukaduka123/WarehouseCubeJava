# Interface guide

How to build a screen on the foundation in `com.warehousecube.ui`. Read `docs/porting-guide.md`
first for the rules that hold everywhere (documents as maps, number text, no placeholders).

| Package | What is in it |
|---|---|
| `com.warehousecube.ui` | `MainApp`, the window |
| `com.warehousecube.ui.shell` | top bar, sections, the registry screens plug into |
| `com.warehousecube.ui.kit` | theme, icons, every control |
| `com.warehousecube.ui.state` | `Store`, `AppState`, `Api`, `Promise`, `Loop` |
| `com.warehousecube.ui.lib` | units, formats, colours, project helpers, `Docs`, `Js` |
| test sources `com.warehousecube.ui.dev` | development backend, `DevMain`, `Snapshot`, `ShellCheck`, `KitGallery` |

Resources are under `src/main/resources/com/warehousecube/ui` (`theme.css`, `fonts/`, `icons/`, `icon.png`).

## 1. Plugging a screen in

A screen is a `Node`. Register it; the window puts it in its place.

```java
public final class PalletScreens implements ScreenModule {
    @Override
    public void install(Store store) {
        Sections.register("pallets", () -> new PalletsScreen(store));
        Sections.registerDialog("freight", FreightDialog::create);   // Function<Store, Modal>
    }
}
```

Name the class in `src/main/resources/META-INF/services/com.warehousecube.ui.shell.ScreenModule`
(one fully qualified class name per line). `MainApp` calls every module once, after the store
exists and before anything is shown. `Sections.register` may also be called directly, at any time.

Places:

| Key | Place |
|---|---|
| `freight`, `pallets`, `consolidation`, `planner`, `loading`, `results` | the whole area under the row of sections |
| `Sections.TRUCK_LEFT` (`"truck.left"`) | left panel of the Truck section, shown while `leftOpen` |
| `Sections.TRUCK_CENTER` (`"truck.center"`) | the middle of the Truck section; takes the free width |
| `Sections.TRUCK_RIGHT` (`"truck.right"`) | right panel, shown while `rightOpen` |

Dialog names are the ones the state uses: `addTruck`, `editTruck`, `import`, `freight`.

Rules:

* A screen is **made anew every time it comes on screen** (section change, panel opened) and
  dropped when it leaves. Keep nothing in the screen that must survive; it lives in the store.
  In the Truck section the middle stays for as long as the section is on screen; the side panels
  are made anew each time they are opened (and both when either is toggled).
* The side panels set their own width; the window gives them the full height.
* Where nothing is registered the window shows nothing there.
* A dialog is made when `store.openDialog(name)` is called and closed when the state names
  another dialog or none. If the `Modal` has no `onDismiss`, the window sets
  `() -> store.openDialog(null)`. The import dialog must set its own:
  `modal.onDismiss(() -> store.openDialog(null, (FileRef) null))` and `closeOnOutside(false)`.
* The window itself handles: Ctrl+S, Ctrl+Shift+S, Ctrl+O; in the Truck section Ctrl+Z, Ctrl+Y,
  Ctrl+Shift+Z in adjust mode and the arrow keys, Home, End, Space in instructions mode; files
  dropped on the window (`store.takeFile`); the confirmation dialog; toasts; the title; the
  question on closing with unsaved changes. Screens do not repeat any of it.

## 2. State

One `Store` for the window. It is given to your module; pass it on to your screens.

### Reading

```java
AppState s = store.get();                       // the state now; never changed in place
Ui.watch(node, store.select(AppState::busy), busy -> label.setText(busy == null ? "" : busy));
Ui.watch(node, store.select(s -> Store.activePlan(s)), plan -> redraw(plan));
Runnable stop = store.subscribe((now, before) -> { ... });   // every change; call stop.run() to end
```

* `store.select(selector)` is an `ObservableValue` that fires only when the selected value
  changed: texts, numbers, booleans and enums by value, everything else (maps, lists, records)
  by identity. Documents are never changed in place, so identity is the right test. A selector
  that builds a new map or list on every call fires on every change of the state: select the
  parts, or a text made of them.
* `Ui.watch(node, value, apply)` calls `apply` when the node enters a scene and on every change
  while it is in one, and lets go when the node leaves. Use it instead of `addListener`, or a
  dropped screen keeps listening.
* Everything on the store is called on the JavaFX thread, and listeners run on it.

`AppState` accessors: `section() wh() whBusy() whJob() whError() palletLabel() consolidationId()
boot() bootError() desktop() customTrucks() recent() project() path() dirty() theme()
resolvedTheme() viewer() leftOpen() rightOpen() lineProblems() truckProblems() usableVolumeM3()
outdated() job() jobError() jobMessage() activePlanId() selected() mode() upTo() playing() speed()
adjust() adjustBusy() adjustError() dialog() editTruckId() importFile() confirm() busy()`.
`theme` is `"system"`, `"light"` or `"dark"`; `resolvedTheme` is `"light"` or `"dark"`.
`mode` is `"view"`, `"instructions"` or `"adjust"`. `job()` is a `Job(id, status, replacePlanId,
cancelling)`, `whJob()` a `WhJob(id, kind, status, cancelling)`, `adjust()` a
`History<Map<String,Object>>`.

Derived values (static, take the state): `Store.activeTruck(s)`, `Store.activePlan(s)`,
`Store.units(s)`, `Store.lengthUnit(s)`, `Store.weightUnit(s)`, `Store.isRunning(s)`,
`Store.selectedStep(plan, selected)`, `Store.trucksToPlan(project)`, `Store.optimizeBlocker(s)`,
`Store.uniqueName(wanted, taken)`. Constants: `Store.SECTIONS` (`Section(key, label, hint)`),
`Store.DEFAULT_VIEWER`.

### Changing

Every method below is an instance method of `Store`. Those returning a `Promise` do their work
through the backend; the others change the state at once.

| Area | Methods |
|---|---|
| Parts | `api()`, `loop()`, `toasts()`, `host()`, `get()`, `subscribe(listener)`, `select(selector)` |
| Start | `init()`, `clearBootError()` |
| Preferences | `resolveTheme(theme)`, `systemThemeChanged()`, `setTheme(theme)`, `setViewer(patch)`, `setWall(wall, on)`, `setPanels(leftOpen, rightOpen)` (null = leave as it is), `setUnits(length, weight)` |
| Questions | `ask(title, description, confirm)`, `ask(title, description, confirm, destructive)` → `Promise<Boolean>`; `answer(ok)` |
| Trucks | `addTruck(template, name)`, `addTruck(template, name, presetKey)` → the truck; `updateTruck(truck)`, `duplicateTruck(id)`, `removeTruck(id)`, `setActiveTruck(id)`, `moveTruck(id, by)`, `saveCustomTruck(truck, label, key)`, `deleteCustomTruck(key)` |
| Freight | `setLines(lines)`, `setLines(lines, importInfo)`, `updateLine(id, patch)`, `addLine(line)`, `removeLines(ids)`, `setSettings(patch)`, `setName(name)` |
| Plans and the viewer | `selectPlan(id)`, `select(key)`, `setMode(mode)`, `setUpTo(step)`, `setPlaying(playing)`, `setSpeed(speed)` |
| Dialogs | `openDialog(name)`, `openDialog(name, editTruckId)`, `openDialog(name, importFile)`; `name` null closes |
| Optimizing | `optimize()`, `cancelJob()` |
| Adjusting by hand | `adjustPlacements(change)` → `Promise<Boolean>`, `adjustUndo()`, `adjustRedo()`, `reoptimizeRest()` |
| Project files | `newProjectAction()`, `openProject(path)` (null = let the user choose), `openProjectFile(file)`, `openProjectFile(file, confirmed)`, `pickFile(accept)`, `saveProject()`, `saveProject(saveAs)` → `Promise<Boolean>`, `removeRecent(path)` |
| Output | `announce(result, what)`, `exportPlans(kind)`, `printInstructions(allPlans)`, `downloadTemplate(format)` |
| Import | `takeFile(file)`, `chooseImportFile()` |
| Sections and pallets | `setSection(section)`, `selectPallet(label)`, `selectConsolidation(id)`, `whRefresh()`, `whAct(action)`, `whAct(action, quiet)` → `Promise<Boolean>`, `importWarehouse(lines, pallets, mode, info)` → `Promise<String>`, `startWhJob(kind)`, `startWhJob(kind, request)`, `cancelWhJob()`, `printPallets(what)`, `printPallets(what, extra)`, `exportPallets()` |

A change of the project marks it unsaved, tells the backend, and starts the checks by itself.

### Calling the backend yourself

Only through `store.api()`. Never call `Backend` directly and never block the JavaFX thread.

```java
store.api().checkTruck(truck)
        .thenRun(r -> problems.set(Docs.maps(r, "problems")))       // on the JavaFX thread
        .rescue(e -> { store.toasts().error(Api.errorText(e)); return null; });
store.api().call("some_method", Docs.of("key", value));              // anything of the contract
```

`Api` has one method per method of `docs/api-contract.md`: `bootstrap setPrefs setDirty
saveCustomTruck deleteCustomTruck checkTruck importOpen importPreview importCommit template
checkLines inputHash optimizeStart jobStatus jobCancel planCheck planOrientations projectSave
projectOpen projectOpenBytes recentRemove exportPdf exportXlsx exportCsv exportPng printHtml
whState whApply whImport whJobStart exportPalletsXlsx printPallets`, and `call(method, params)`,
`fileToBase64(file)`, static `errorText(e)`, `bytesToBase64(bytes)`, `whProject(project)`.

Calls run one after the other on one background thread, in the order asked; the answer arrives
on the JavaFX thread. An answer with `ok: false` rejects the promise with an `ApiError` whose
message is the backend's text.

`Promise<T>`: `then(f)`, `thenAsync(f)` (f returns a promise), `thenRun(consumer)`, `rescue(f)`,
`rescueAsync(f)`, `finallyDo(runnable)`, `Promise.all(loop, list)`, `Promise.resolved(loop, v)`,
`Promise.rejected(loop, e)`, `new Promise<>(loop)` with `resolve(v)` / `reject(e)`. Listeners
run after the code that is running now has returned, never inside the call that settles.

`store.loop()`: `later(millis, task)` (returns a `Cancel`), `post(task)` from any thread,
`frames(n, task)`, `background(work)`. Use these, not `Platform.runLater` or your own threads,
so that tests with a virtual clock can drive your code.

### Documents

`Docs` reads and changes documents without changing them in place: `map list maps str num
integer bool find byKey same of listOf with merge without append mapEach filter replaceByKey
objects`. `Js` gives number and JSON text exactly as the TypeScript interface did:
`Js.str toFixed grouped round stringify parse trim`. The rest of `lib`: `Units`, `Format`,
`Coords`, `Colors`, `Project`, `Structures`, `Instructions`, `History`, `Capture`.

## 3. Theme

`Theme.install(scene)` is done by the window. A floating window of your own gets
`Theme.install(root)`. `Theme.isDark()` / `Theme.darkProperty()` tell the theme; change it only
with `store.setTheme`.

### Colours

Looked-up colours, defined for light and dark. Use them in CSS (`-fx-background-color: -color-muted;`)
or in a `setStyle`. Never write a hex colour for anything that has a token.

`-color-background -color-foreground -color-card -color-card-foreground -color-popover
-color-popover-foreground -color-primary -color-primary-foreground -color-secondary
-color-secondary-foreground -color-muted -color-muted-foreground -color-accent
-color-accent-foreground -color-destructive -color-border -color-input -color-ring -color-success
-color-success-fg -color-warning -color-warning-fg -color-serious -color-danger -color-danger-fg
-color-info -color-highlight -color-highlight-fg`

JavaFX cannot make a looked-up colour transparent, so the opacities in use are tokens of their
own: the name plus the percent, for example `-color-ring-50`, `-color-primary-10`,
`-color-primary-15`, `-color-primary-80`, `-color-muted-50`, `-color-foreground-10`,
`-color-foreground-55`, `-color-foreground-60`, `-color-destructive-10/20/30/40/50`,
`-color-input-30/50/80`, `-color-success-10/20`, `-color-warning-15/25`, `-color-danger-10/20/90`,
`-color-muted-foreground-45`. The full list is at the top of `theme.css`. If you need one that
is not there, add it to **both** blocks (`.root` and `.root.dark`), computed from that theme's
colour.

**`-color-current`** is the colour of text and icons. Set it on a container and everything
inside follows. The `text-*` classes set it.

### Utility classes

Add with `Ui.cls(node, "text-sm font-medium text-muted-foreground")` or the `cls(...)` of a kit control.

| Kind | Classes |
|---|---|
| Size | `text-2xs` 11, `text-xs` 12, `text-sm` 14, `text-base` 16, `text-lg` 18, `text-xl` 20, `text-2xl` 24, `text-3xl` 30, `text-4xl` 36; `leading-none` |
| Weight | `font-normal`, `font-medium`, `font-semibold`, `font-bold` |
| Digits | `tnum` (digits of equal width: every column of numbers); `font-mono` |
| Other type | `underline`, `italic`, `label-caps` (small grey heading of a group) |
| Text colour | `text-foreground text-muted-foreground text-primary text-primary-foreground text-card-foreground text-popover-foreground text-secondary-foreground text-accent-foreground text-destructive text-success text-success-fg text-warning text-warning-fg text-serious text-danger text-danger-fg text-info text-highlight-fg text-background text-white` |
| Surface | `bg-background bg-card bg-popover bg-muted bg-muted-50 bg-secondary bg-accent bg-primary bg-primary-10 bg-primary-15 bg-success-10 bg-warning-15 bg-warning-25 bg-danger-10 bg-highlight bg-transparent`; `panel` (card with hairline border and rounded corners) |
| Border | `border border-t border-r border-b border-l border-input border-dashed` |
| Corners | `rounded-sm` 3.6, `rounded` 4, `rounded-md` 4.8, `rounded-lg` 6, `rounded-xl` 8.4, `rounded-2xl` 10.8, `rounded-full` |
| Shadow, cursor | `shadow-sm shadow-md shadow-lg`, `cursor-pointer` |

Facts to know:

* Weights are font families: `font-medium` is the family `"Geist Medium"`, `font-semibold`
  `"Geist SemiBold"`, `tnum` `"Geist Tnum"` (`Theme.FONT*`). In your own CSS write
  `-fx-font-family: "Geist Medium";`, not `-fx-font-weight: 500` (JavaFX knows only normal and bold).
  `tnum` together with `font-medium` or `font-semibold` works; put both classes on the node.
* A `Label` with a size class is as high as the line of that size was in the browser
  (`text-sm` 20 pixels, `text-xs` 16). `leading-none` removes that.
* `border-*` classes for one side and `rounded-*` set the same properties as `border`; one
  border class per node.
* Spacing is in steps of 4 pixels: `Ui.sp(2.5)` is 10. `Ui.row(gap, ...)`, `Ui.col(gap, ...)`,
  `Ui.pad(region, ...)` take steps.
* A control's fill or border that may be see-through must not be built from stacked
  backgrounds: the lower layer shows through. Use `-fx-border-color` for borders and focus rings,
  as `theme.css` does (ring: second border with `-fx-border-insets: -3`).
* Mark a wrong value with `Ui.invalid(node, true)` (red border); the style sheet reacts to the
  states `invalid`, `expanded`, `current`, set with `Ui.pseudo(node, name, on)`.

`Ui` also has: `text(text[, classes])`, `wrapped(text, classes)`, `run(text[, classes])` +
`flow(runs...)` for mixed text, `spacer()`, `grow(node)`, `fixed(region, w, h)`, `hline()`,
`vline(height)`, `css(paint)`, `toggleCls(node, cls, on)`.

## 4. Icons

`Icons.of(Lucide.SAVE)` is 16 pixels; `Icons.of(Lucide.CHEVRON_DOWN, 14)`;
`Icons.of(Lucide.UPLOAD, 24, "text-primary")`. An `Icon` takes `-color-current`; `icon.color(paint)`
fixes a colour, `icon.size(px)` changes the size. The stroke scales with the size.

`Lucide` has every icon the interface uses, named after the import with underscores:
`FilePlus2` → `FILE_PLUS_2`, `Trash2` → `TRASH_2`, `Loader2` → `LOADER_2`, `MoreHorizontal` →
`MORE_HORIZONTAL`. All 69: `ARROW_DOWN ARROW_LEFT ARROW_RIGHT ARROW_UP BOOKMARK BOXES CHECK
CHEVRON_DOWN CHEVRON_FIRST CHEVRON_LAST CHEVRON_LEFT CHEVRON_RIGHT CHEVRON_UP CHEVRONS_DOWN
CHEVRONS_UP CIRCLE_ALERT CIRCLE_CHECK CIRCLE_MINUS COMBINE COPY DICES DOWNLOAD EYE EYE_OFF
FILE_IMAGE FILE_PLUS_2 FILE_SPREADSHEET FILE_TEXT FOLDER_OPEN INFO LAYERS LIST_ORDERED LOADER_2
LOCK LOCK_OPEN MOON MORE_HORIZONTAL OCTAGON_X PANEL_LEFT_CLOSE PANEL_LEFT_OPEN PANEL_RIGHT_CLOSE
PANEL_RIGHT_OPEN PAUSE PENCIL PENCIL_RULER PLAY PLUS PRINTER REDO_2 REFRESH_CW ROTATE_CCW ROUTE
RULER SAVE SAVE_ALL SCAN_LINE SEARCH SETTINGS_2 SPARKLES SUN TABLE_2 TAG TRASH_2 TRIANGLE_ALERT
TRUCK UNDO_2 UPLOAD WRENCH X`. Do not draw icons of your own and do not add image files.

## 5. Test identifiers

Every node that had a `data-testid` gets the same identifier:

```java
Tid.set(node, "plan-by-pallet");          // or control.tid("plan-by-pallet") on kit controls
Node n = Tid.find(scene, "plan-by-pallet");
List<Node> rows = Tid.findAll(scene, "pallet-row");
Node inPopup = Tid.find("units-metric");  // any open window: menus and popovers float in their own
Tid.isShown(n);
```

The identifier is also the node's `id`. Several nodes may share one (rows). Identifiers the
foundation already uses: `app boot-screen boot-error boot-retry top-bar project-name
unsaved-indicator new-button open-button recent-button recent-menu recent-item recent-remove
save-button save-as-button units-button units-imperial units-metric units-length units-weight
theme-toggle section-nav section-<key> section-truck-page toggle-left-panel toggle-right-panel
drop-overlay confirm-dialog confirm-cancel confirm-ok toaster toast toast-close`.

## 6. Controls

All in `com.warehousecube.ui.kit`. Setters return the control, so they chain. Each has
`tid(id)`; most have `cls(classes)`, `label(text)` (the name for screen readers; needed on a
button that is an icon alone) and `disabled(boolean)`. Setting a value with the kit's setter
(`value`, `checked`, `pressed`) does **not** call the change listener; only the user does. That
is what lets a control follow the state without loops.

| Control | Use |
|---|---|
| `Btn` | `new Btn("Save", Lucide.SAVE).variant(Btn.Variant.GHOST).size(Btn.Size.SM).tid("save-button").onClick(...)`. Variants `DEFAULT OUTLINE SECONDARY GHOST DESTRUCTIVE LINK DANGER`; sizes `DEFAULT` 32, `XS` 24, `SM` 28, `LG` 36, `ICON` 32, `ICON_XS` 24, `ICON_SM` 28, `ICON_LG` 36. Also `icon`, `iconEnd`, `iconSize`, `text`, `tip(text[, side])`, `expanded`, `height(px)`, `width(px)`; classes `rounded-r-none`, `rounded-l-none` join two buttons. Where the TypeScript had `size="sm" className="h-8"`, write `.size(Btn.Size.SM).height(32)` |
| `Toggle`, `ToggleSet` | `new Toggle("Bold").pressed(true).onChange(on -> ...)`; variants `DEFAULT OUTLINE`, sizes `DEFAULT SM LG`. `ToggleSet.single()` / `.multiple()`, `add(value, text[, icon])`, `value(...)`, `value()`, `values()`, `onChange`, `onChangeAll`, `spacing(0)` joins them into one bar |
| `Input` | one line, 32 high: `placeholder`, `value(text)`, `onInput(text -> ...)`, `invalid(boolean)`. Class `input-ghost` looks like text until pointed at |
| `Textarea` | several lines, grows with the text: `placeholder`, `value`, `onInput`, `invalid` |
| `FormLabel` | label of a control: `new FormLabel("Name").forControl(input)` |
| `Check` | `new Check("Stackable").checked(true).onChange(on -> ...)`; `new Check()` without words |
| `Switch` | `new Switch().checked(on).onChange(...)`, `size(Switch.Size.SM)` |
| `RangeSlider` | `new RangeSlider(min, max, value).step(1).onChange(v -> ...).onCommit(v -> ...)`, `value(v)`, `range(min, max)` |
| `NativeSelect` | the select of forms and tables, as wide as its room: `option(value, label)`, `options(list)`, `value(v)`, `value()`, `onChange(v -> ...)`, `invalid` |
| `Select` | select as wide as its content with a tick on the chosen row: as `NativeSelect` plus `placeholder`, `size(Select.Size.SM)` |
| `Tabs` | `add(key, label[, icon], panel)`, `value(key)`, `onChange`, `variant(Tabs.Variant.LINE)`, `list()` |
| `Badge` | `new Badge("3", Badge.Variant.SECONDARY)`; variants `DEFAULT SECONDARY DESTRUCTIVE OUTLINE GHOST LINK`; `icon(...)` |
| `Pill` | status with icon and words: `new Pill(Tone.SUCCESS, "Packed")`; `icon(false)` leaves the icon out. `Tone`: `NEUTRAL INFO SUCCESS WARNING DANGER`, `Tone.of("warning")` |
| `Callout` | notice in a panel: `new Callout(Tone.WARNING, "Title", "Words")`, `body(Node...)` for anything else |
| `Meter` | ratio as a bar: `new Meter(0.59, Meter.MeterTone.PRIMARY)`, `new Meter(value, tone, height)`, `value(v)` slides, `label(text)`. Without a tone it is grey |
| `Progress` | `new Progress(60)` (0 to 100), `value(v)` |
| `Sep` | hairline: `new Sep()`, `new Sep(true)`, `Sep.vertical(24)` |
| `Spinner` | `new Spinner()`, `new Spinner(14)` |
| `Field` | label above, hint or error below: `new Field("Name", input).hint("...").error(textOrNull)` |
| `UnitField` | number in the user's unit for a stored metric value, see below |
| `Tip` | `Tip.install(node, "Words", Side.BOTTOM)`; appears after 300 ms. Use it wherever the TypeScript had a `Tooltip` or a `title` |
| `Popover` | `new Popover().width(256).padding(3).align(Popover.Align.END)`, `add(nodes)`, `toggle(opener)`, `hide()`, `onOpenChange` |
| `DropMenu` | `clear()`, `label(text)`, `separator()`, `item(text[, icon], action)`, `item(node, action)`, `node(node)`, `width(px)`, `align`, `toggle(opener)`; an item has `tid`, `destructive()`, `inset()`, `disabled`, `shortcut("Ctrl+S")`, `keepOpen()` |
| `Modal`, `AlertModal` | dialogs, see below |

Stock JavaFX controls that have no kit class (`TableView`, `ListView`, `ScrollPane`,
`SplitPane`, `ContextMenu`, `Hyperlink`, `RadioButton`, `ProgressBar`, `Tooltip`) are styled by
the theme and may be used as they are.

### UnitField

```java
UnitField length = new UnitField(store, "Length", UnitField.Quantity.LENGTH)
        .required(true).testId("truck-length").onChange(v -> draft = Docs.with(draft, "length", v));
length.value(Docs.num(truck, "length"));     // again whenever the stored value may have changed
```

Quantities: `LENGTH` (stored in cm), `WEIGHT` (kg), `FLOOR` (kg/m²), `PLAIN`. Options:
`required`, `min(Double)`, `integer`, `placeholder`, `hint`, `error` (from outside; goes before the
field's own), `disabled`. It reports only when the text really changed (`null` when emptied and
not required), shows its own errors ("Required", "Not a number", "Whole number", "Cannot be
negative", "At least N", "Must be greater than 0"; `problem()` returns the current one) and
follows a change of units by itself.

### Dialogs

```java
Modal dialog = new Modal().maxWidth(768).maxHeight(0.9).tid("add-truck-dialog");
dialog.header("Add a truck", "Choose a preset or describe your own.");
dialog.body().getChildren().add(Ui.grow(content));
dialog.footer(cancel, add);          // the grey strip, buttons at the right
```

* Opens inside the window over the dimmed content: `open()`, `open(node)`; `close()`; `isOpen()`.
* Width: 384 unless `maxWidth(px)`; `maxWidthFraction(0.97)` together with it for
  `min(97vw, 1500px)`; never wider than the window less 32. Height: `height(0.92)` for a fixed
  part of the window's height (`h-[92vh]`), `maxHeight(0.9)` for a limit. `gap(px)` between the parts
  (16; the large dialogs use 12).
* `panel()` is the column itself if header/body/footer do not fit your layout;
  `Modal.title(text)` and `Modal.description(text)` give the two text styles.
* Close button at the top right (`closeButton(false)` removes it), Escape, and a click beside
  the dialog all call `onDismiss`; without one the dialog closes. `closeOnOutside(false)`,
  `closeOnEscape(false)` switch those off. `onClosed` is told afterwards.
* The keyboard goes to the first control (`initialFocus(node)` chooses another) and stays in
  the dialog. Enter presses the button that has the keyboard.
* For a dialog the state opens, register it (section 1) and do not call `open` yourself.

A question is asked through the store, never with a dialog of your own:

```java
store.ask("Delete the truck?", "Its plan is deleted with it.", "Delete", true)
        .thenRun(ok -> { if (ok) store.removeTruck(id); });
```

`AlertModal` is the same thing for a question that is not the store's:
`new AlertModal(title, description).action("Delete", true, run).onCancel(run).open()`.

### Toasts

```java
store.toasts().success("Project saved", path);   // also error, info, warning, message
```

Title, optional second line, four seconds (`show(kind, title, description, millis)` for another
time; `dismiss(id)`). Bottom middle, three at a time. Most store actions already raise their own.

### Files, printing

`store.pickFile(".xlsx,.xls,.csv")` → `Promise<FileRef>` (null when nothing was chosen).
`FileRef` has `name()`, `read()`. Printing and downloads go through store actions
(`printInstructions`, `printPallets`, `exportPlans`, `exportPallets`, `downloadTemplate`). A page
to print is opened in the system's browser with its print dialog; there is no web view in the
application.

## 7. Running and looking

The application's own backend may not exist yet; the interface is run against the development
server of the TypeScript application's repository. Start it from a scratch folder with its own
data folder, and stop it when you are done:

```
cd <scratch>
PYTHONPATH=<WarehouseCubeApp>/src WAREHOUSECUBE_DATA_DIR=<scratch>/data \
  <WarehouseCubeApp>/.venv/Scripts/python.exe -m wcapp.devserver --port 8791 --out <scratch>/out
```

Build into a directory of your own and write the class path once:

```
mvn -q -B -DbuildDirectory=target-me -DskipTests test-compile dependency:build-classpath -Dmdep.outputFile=target-me/cp.txt
CP="target-me/classes;target-me/test-classes;$(cat target-me/cp.txt)"
```

| What | Command |
|---|---|
| The window | `java -cp "$CP" com.warehousecube.ui.dev.DevMain [file.warehousecube]` |
| A picture | `java -Dwarehousecube.snapshots=target-me/snapshots -cp "$CP" com.warehousecube.ui.dev.Snapshot --name pallets --section pallets` |
| The shell's checks | `java -cp "$CP" com.warehousecube.ui.dev.ShellCheck` (prints one line per check; exit code 0 when all hold) |

System properties: `warehousecube.port` (8791), `warehousecube.window=1440x900` (a fixed size
instead of maximized), `warehousecube.snapshots` (folder of pictures, `target-ui/snapshots`).

`Snapshot` options: `--name`, `--size 1440x900`, `--theme light|dark`, `--section <key>`,
`--open <file>`, `--wait <ms>`, `--click <test id>` and `--hover <test id>` (repeatable),
`--show gallery|confirm|toasts|drop|modal|alert|dirty` (repeatable). It writes
`<name>.png` and, for every open menu, popover or tooltip, `<name>-float-N.png`, then exits.
`--show gallery` is every control on one page. `--theme` is saved by the backend like any
preference: pass it every time. Do not run it with `-Dprism.order=sw`: the software renderer
leaves the toasts out of the picture when a dialog is open. Compare your pictures with
`docs/screenshots/*.png` of the TypeScript repository.

For your own screen in a picture, register it through your `ScreenModule` (test and main class
paths are both on `$CP`) and use `--section`, `--click`.

Tests: logic belongs in the store or in plain classes and is tested with JUnit without a
window. `src/test/java/com/warehousecube/ui/state` has `FakeBackend` (scripted answers, records
every call), `TestLoop` (a clock moved by hand: `loop.advance(...)`, see `StoreTest`) and
`FakeHost`. `mvn -q -B -DbuildDirectory=target-me -Dtest='com.warehousecube.ui.**'
-Dsurefire.failIfNoSpecifiedTests=false test` runs the interface's tests.

## 8. Conventions

* Texts are the same, character for character, as in the TypeScript interface, including `…`, `·`, `–` and `×`.
* Numbers and dates for the user go through `Units`, `Format` and `Js`, never `String.format`
  with the default locale. Every `String.format`, `toLowerCase`, `toUpperCase` takes `Locale.ROOT`.
* Documents are never changed in place: `Docs.with`, `Docs.merge`, `Docs.append`.
* No colour, size or font outside the tokens and classes above; screen-specific rules go into a
  style sheet of your own next to your classes, added with `getStylesheets().add(...)` on your
  screen's root, using the same tokens.
* Lists that can be long (`freight`, `pallets`) use `TableView` / `ListView`, which draw only
  the rows on screen.
* Nothing blocks the JavaFX thread: no file reading, no backend call, no `Thread.sleep`.
* One screen, one package of your own under `com.warehousecube.ui`; do not change the kit, the
  shell or the store without telling whoever owns them.
