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

## Pallet workflow building blocks

Package `com.warehousecube.ui.wh` holds what the screens of the pallet workflow (Freight,
Pallets, Consolidation, Load Planner, Loading Mode, Results) are built from. Everything in it
is public. Its style sheet (`Wh.STYLESHEET`, classes `wh-*`, `row-*`) is added by `Page`,
`Side` and `RowList` themselves; a root of your own gets it with `Wh.styled(node)`.
`com.warehousecube.ui.freight.FreightStatusScreen` is a complete screen built from these parts.

### Words and colours: `Labels`

| Member | What it is |
|---|---|
| `PACKING_LABEL`, `LOADING_LABEL` | status key → words ("in_packing" → "In Packing") |
| `LOADING_TONE` | loading status → `Tone` of its pill |
| `showKind(unit)`, `showKind(unit, now)` | what a unit of a plan is drawn as: `loaded`, `ready`, `in_packing`, `forecast`, `loose`, `consolidated` |
| `KIND_COLOR`, `KIND_LABEL`, `KIND_GLASS` | colour (hex), legend text and "drawn see-through" of each kind, in legend order |
| `DECK_COLOR`, `UNVERIFIED` | colour of a pallet deck; colour of what is not verified |
| `positionText(unit, lengthUnit)` | "On the floor, 48 in from the front wall, …" / "ON TOP OF PLT-001 (…)" / "No position" |
| `grossText(kg, weightUnit)` | a weight for reading, "not known" for null |

`new PackingPill(status)` and `new LoadingPill(status)` are the pills of the two statuses
(`.status(next)` changes them, `.tid(id)` names them).

### Layout of a page

```java
Page page = new Page("section-pallets-page",          // fills the section; test id of the page
        new Side(                                     // scrolling column, 352 px (Side.WIDTH; .width(px))
                new Block("Pallet", facts).action(button),   // titled block with a line under it
                new Block(new SafetyNote()).noBorder()),
        Ui.grow(centre));                             // takes the rest
page.content(other);                                  // replace what the page shows
```

| Class | Use |
|---|---|
| `Page(testId, children…)` | root of a section: its children side by side, as high as the page; a `Side` keeps its width, a child made to grow (`Ui.grow`) takes the rest. `content(children…)` replaces them |
| `Side(children…)` | scrolling side column. `width(px)`, `add(…)`, `column()` (its VBox), `cls`, `tid` |
| `Block([title,] children…)` | block of a side column. `title(String or Node)`, `action(node)` (right of the title), `add`, `content` (replace), `noBorder()`, `cls`, `tid` |
| `Stat(label, value)` | figure card. `label`, `value(text)` / `value()`, `note(String or Node)` / `note()`, `tone(Tone)` (null: plain) / `tone()`, `tid` |
| `Facts` | two-column list of facts. `row(String, String)`, `row(String, Node)`, `row(Node, Node)`, `clear()`, `tid` |
| `Empty(title, children…)` | centred "nothing here yet". `words(text)`, `buttons(nodes…)`, `add`, `tid` |
| `SafetyNote` | the planning-aid note (`SafetyNote.TEXT`), test id `safety-note` |
| `JobProgress(store)` | shows the running calculation of the state with its Cancel button (`wh-job`, `wh-job-cancel`); hidden when none runs. `JobProgress.text(job)` gives its words |
| `WhError(store)` | callout (`wh-error`, `WhError.TITLE`) shown while the state has a pallet-figures error |
| `CardGrid(gap, columns, children…)` | cards in equal columns; `.from(windowWidth, columns)` changes the number of columns from a window width on (`new CardGrid(8, 2, …).from(768, 3).from(1280, 6)`) |
| `FlowRow(hgap[, vgap], children…)` | a row that wraps; `pushRight(child)` moves that child and what follows to the right edge, `alignBottom()` |

Classes for small parts: `wh-switch` on an `HBox` of plain `Button`s makes a segmented
switch (the chosen button has the pseudo-class `pressed-on`: `Ui.pseudo(button, "pressed-on", true)`),
`wh-input-sm` a 28 px high input, `wh-note` a small muted note.

### Tables with many rows: `RowList`

`RowList<T>` is a table with a header that stays, built on `ListView`: only the rows on screen
exist, however many items there are (10,000 freight lines: 16 rows built). Columns are tracks
shared by the header and every row, so they line up; when the columns do not fit, the list
scrolls sideways and the header follows.

```java
RowList<Map<String, Object>> table = new RowList<>(29, 37);          // header height, row height
table.tracks(List.of(Tracks.px(32), Tracks.flex(120, 2), Tracks.flex(80, 1)), 0);   // 0: no wider floor
table.header().getChildren().setAll(
        GridRow.cell(pickAll, Pos.CENTER, 0),
        GridRow.cell(Ui.text("SKU", "text-xs font-medium"), Pos.CENTER_LEFT, 8),
        GridRow.cell(Ui.text("Packed", "text-xs font-medium"), Pos.CENTER_RIGHT, 8));
table.rows(() -> new MyRow(table.trackSet()));
table.empty(Ui.text("Nothing matches.", "text-sm text-muted-foreground"));
table.items(lines);          // keeps scroll position and focus; rows whose item is the same object stay
table.refresh();             // show every row on screen again (state outside the items changed)

final class MyRow extends RowList.Row<Map<String, Object>> {
    MyRow(TrackSet tracks) { super(tracks, 37); cls("row-line"); /* build the cells once */ }
    @Override protected void show(Map<String, Object> item, int index) { /* fill the cells */ }
}
```

* `Tracks.px(width)` is a fixed column, `Tracks.flex(min, weight)` one that is at least `min`
  wide and shares the free room by weight. `Tracks.resolve(tracks, width)` and
  `Tracks.minWidth(tracks)` are the arithmetic; `TrackSet` holds the tracks a table shares
  (`set(tracks, floor)`, `tracks()`, `size()`, `minWidth()`, `widths(width)`).
* `GridRow(tracks, height)` lays its children out on the tracks, one child per track.
  `GridRow.cell(content, Pos, padding)` wraps a node at its natural size; `GridRow.fill(region, padding)`
  stretches it over the cell (inputs, selects). Row classes: `row-line` (line under the row),
  `row-danger` (red tint).
* A row is reused for other items while scrolling: keep nothing about an item in the row
  except what `show` sets, and compare before setting a text field so that typing is not
  overwritten (see `FreightStatusScreen.PackedInput`).
* Other members: `rowHeight()`, `items()`, `shownRows()`, `forEachRow(action)`, `rowAt(index)`
  (null when not on screen), `scrollTo(index)`, `view()` (the `ListView`), `tid`, `cls`.
  Inside a row: `item()`, `index()`.
* A press on a row outside a control moves the focus to the table, so that a field being
  edited is left and commits; rows are never "selected".

### Small helpers

| Helper | Use |
|---|---|
| `Hint.set(node, text)` / `Hint.textOf(node)` | tooltip that costs nothing until the mouse first enters the node: use it in rows instead of `Tip` (null or empty text removes it) |
| `Data.set(node, name, value)` / `Data.get` / `Data.find(root, name, value)` | a named value on a node, for what the web interface kept in `data-…` attributes (`Data.set(row, "line", id)`) |
| `TextMeasure.width(text, family, size)` | width of a text in pixels, cached; for columns as wide as their content |

## The 3D viewer

Package `com.warehousecube.ui.viewer`. `TrailerViewer` is the whole component: the 3D picture
of a truck (or of one pallet) and its load, the view buttons, the display tools, the legend,
the text labels and the details card. It draws exactly the placements it is given.

```java
TrailerViewer viewer = new TrailerViewer(store)
        .truck(truck)                       // length_cm, width_cm, height_cm, door sizes, structures
        .lines(plan.lines)                  // a placement's "line" is an index into this list
        .placements(placements)             // step, line, unit, x, y, z, l, w, h
        .upTo(placements.size())            // steps 1..upTo are on the truck
        .selected(step)                     // or null
        .onSelect(step -> ...);             // Long step of the clicked unit, or null
parent.getChildren().add(viewer);           // a Region: it takes the size it is given
```

Every setter can be called again at any time, with the same value at no cost; the picture is
brought up to date once, on the next frame (`flush()` does it at once). Documents are compared
by identity, as everywhere: hand in a new list when the placements changed.

### What it reads from the store

The display options are the user's and are kept in the preferences: `store.get().viewer()`
with `projection` ("perspective" / "orthographic"), `colorBy`, `labels`, `measurements`,
`outlines`, `freeSpace`, `seeThrough`, `ghostRemaining` and `walls` (`left`, `right`, `front`,
`doors`, `roof`, `floor`). The viewer's own tools change them with `store.setViewer(patch)`
and `store.setWall(name, on)`; a screen can do the same. The theme (`resolvedTheme`) and the
units of the project are followed too.

### Options

| Method | Default | Meaning |
|---|---|---|
| `truck(Map)` | – | the space that is drawn; coordinates are centimetres: x from the front wall, y from the left wall, z above the floor. A truck of another size frames the camera anew |
| `lines(List<Map>)` | empty | the freight lines; used for colours, labels, the details card |
| `placements(List<Map>)` | empty | the placed units |
| `upTo(double)` | 0 | the loading sequence is shown up to this step |
| `current(Number)` | null | the step being loaded now: yellow, with a heavy frame |
| `selected(Number)` | null | the step of the selected unit: framed, details card, measurements |
| `onSelect(Consumer<Long>)` | nothing | a click on a unit gives its step; a click beside the load, a right-click beside it and the close button of the card give null. The viewer does not keep the selection: answer with `selected(...)` |
| `loadLength(Double)` | null | where the load ends (cm): the rest is shown as free at the doors when the user has "Free space at the doors" on and the whole sequence is shown |
| `inspector(boolean)` | true | show the details card of the selected unit |
| `legend(boolean)` | true | show the colour legend |
| `paint(ViewerPaint)` | null | colours of the caller's instead of the user's colouring (see below) |
| `frameOf(LongFunction<Map>)` | null | the outline of a step that is drawn as several boxes (see below) |
| `variant(Variant)` | `TRAILER` | `PALLET`: the space is one pallet: only the floor is drawn, no wall labels |
| `label(String)` | "3D view of the truck" | the name for assistive technology |
| `overlay(Node...)` / `overlays()` | none | nodes laid over the whole view (a hint, a stamp); give them no background and `setPickOnBounds(false)` so that the view stays usable around them |
| `cls(String)`, `tid(String)` | `trailer-viewer` | style classes; another test identifier |

Reading back: `view()` / `view(key)` (iso, top, left, right, front, rear: frames the whole
truck), `shownCount()`, `hidden()` (legend keys the user switched off), `tier()`,
`tagTexts()` (the labels on screen, for checks), `scene()` (the `SceneView`, null without 3D).

### Placements and parts

A placement is a map with `step`, `line`, `unit`, `x`, `y`, `z`, `l`, `w`, `h` (numbers).
The viewer draws one box per placement. A screen that shows a unit as several boxes (a pallet
and the cartons on it) passes one placement per part, all with the step of the unit; steps
need not be unique. Then `frameOf` gives the outline of the whole:

```java
viewer.placements(parts)                                   // several entries per step
      .frameOf(step -> wholeUnits.get(step));              // {x, y, z, l, w, h, step}; null: the step's own box
```

The frame of the selected and of the current step and the measurements use that box.
Units of a line whose `freight_type` is "irregular" are drawn see-through.

### Colours of the caller: `ViewerPaint`

```java
ViewerPaint paint = new ViewerPaint("Loading status",
        p -> loaded(p) ? "#16a34a" : "#9aa3b2",            // colour of a placement, #rrggbb
        p -> !loaded(p),                                    // see-through? (may be null: none)
        List.of(new ViewerPaint.Entry("Loaded", "#16a34a", false),
                new ViewerPaint.Entry("To load", "#9aa3b2", true)));
viewer.paint(paint);
```

With a paint the "Colour by" list is hidden and the legend (`status-legend`) shows the paint's
title and entries. Keep the `ViewerPaint` in a field and make a new one only when its answers
change: a new object colours every unit anew.

### The loading sequence

`upTo(n)` shows steps 1..n; units of later steps are left out, or drawn as outlines when the
user has "Outline freight still to load" on. `current(step)` marks the unit being loaded.
The freight is held in meshes of 256 units; a change of `upTo` rebuilds only the meshes whose
units changed, so a slider or a timer may call it for every step (10,000 units: about 4 ms a
step). `Drawing.compute(...)` is the rule as a plain function, for tests.

### Pictures

`viewer.snapshot()` gives a `WritableImage` of the 3D picture alone on white, at the device
pixels of the screen (size of the view times the screen's scale, held between 1 and 2);
`viewer.capturePng()` gives it as a PNG data URL. While a viewer is in a window it is what
`Capture.capture()` returns, so the exports of the store find the view that is on screen.

### Mouse

Drag turns, right-drag (or Ctrl/Shift-drag) moves, the wheel or a middle-drag zooms; the
distance stays between 0.5 m and 160 m. A click on a unit selects it, pointing at one names
it at the bottom right. The camera is not moved by the keyboard.

### Other classes of the package

| Class | Use |
|---|---|
| `SceneView` | the 3D picture alone (a `Region`): `show(Input)`, `view(name)`, `camera()`, `snapshot(scale)`, `unitAt(x, y)`, `onPick` / `onHover` / `onMissed` / `onCamera`; knows nothing of the store |
| `OrbitCamera` | the camera's arithmetic without any graphics: `frame`, `rotate`, `pan`, `dolly`, `project`, `rayThrough` |
| `SceneData` | themes, grid spacing, the text labels, `freeRegion`, `atlasLayout` |
| `Drawing` | which units are shown and in which colour; finding the unit under the pointer |
| `Geometry`, `Palette`, `Shade`, `LabelAtlas` | the meshes, their colour picture, the lighting, the label stickers |
| `EmptyCanvas` | the empty area shown while there is no truck (`viewer-canvas-empty`) |

Test identifiers: `trailer-viewer`, `viewer-canvas`, `viewer-failed`, `view-iso`, `view-top`,
`view-left`, `view-front`, `view-rear`, `view-reset`, `color-by`, `walls-toggle`,
`labels-toggle`, `layers-button`, `layers-slider`, `layers-text`, `display-options`,
`free-space-toggle`, `legend`, `legend-entry`, `status-legend`, `viewer-count`, `inspector`,
`inspector-step`, `inspector-sku`.

Looking at it: `com.warehousecube.ui.center.CenterCheck` (test sources) drives the Truck
section against the development server and writes pictures; `com.warehousecube.ui.viewer.ViewerBench`
measures the view with 10,000 units.

## Pallet workflow screens

Package `com.warehousecube.ui.wh`, registered by `WhScreens` (a `ScreenModule`): `PalletsScreen`
with `PalletDetail` ("pallets"), `ConsolidationScreen` ("consolidation"), `PlannerScreen`
("planner"), `LoadingScreen` ("loading") and `WhResultsScreen` ("results"). Their own styles are
in `screens.css` next to `wh.css`.

Each screen has a model beside it that holds its rules and words and no control:
`PalletsModel`, `ConsolidationModel`, `PlannerModel`, `LoadingModel` (its `Sequence` is the
loading of one approved plan: one entry per move, a banded stack being one), `WhResultsModel`.
`PalletScene` turns a pallet or a plan record into what the viewer draws; `PalletViewer` and
`PalletTrailer` put it on a `TrailerViewer`.

A screen is built once and brought in line with the state in place, so that a field keeps its
focus while the backend answers:

| Class | Use |
|---|---|
| `Watch.on(node, store, deps, render)` | run `render` whenever one of the values `deps` reads from the state is another one, while the node is in a window |
| `Memo` | `changed(part, values…)`: rebuild a part only when what it shows changed |
| `Txt` | a line with words in bold and links in it: `Txt.flow(classes, Txt.t(…), Txt.b(…), Txt.link(…, action))` |
| `Press.on(region, action)` | a row or card that is pressed like a button (mouse, Enter, Space) |
| `AutoTable` | a table whose columns are as wide as their content, with `cap` and `shrinkTo` per column |
| `XScroll`, `YScroll` | a horizontal scroller as high as its content; a list that scrolls beyond a height |
| `Vals` | values of documents as the screens read them: `truthy`, `text`, `toNumber`, `boxCount` |

One rule is deliberate: a consolidation plan can be approved
when it passed its checks and has steps to carry out (`ConsolidationModel.approveDisabled`),
so a plan that stacks whole pallets, which moves no box, can be approved too.

Airbags in the Load Planner: `PlannerScreen` asks the backend (`wh_airbags`) for the plan on
screen whenever the plan or one of the two widths (`airbag-min-gap`, `airbag-max-gap`) is another
one, and shows the answer as the tile `plan-airbags`, the block `plan-airbag-block` (line
`plan-airbags-large` for gaps with more than three bags side by side, list `plan-airbag-list`
with rows `plan-airbag`, sentence `plan-airbag-note`) and, through
`PalletTrailer.airbags(bags)`, as boxes in the trailer view (`PalletScene.airbagParts`: step 0,
line -1, flag `airbag`; colour `Labels.AIRBAG_COLOR`, solid, legend entry
`Labels.AIRBAG_LABEL`). Two small entries of `TrailerViewer` serve them and change nothing
while they are not used: `extras(which, name)` names placements that are no units, which the
count under the view (`viewer-count`) then lists apart ("150 of 150 units shown · 14 airbags ·
…"), and `marks(tags)` adds text labels of the caller that are shown while the labels are on
(`PalletScene.airbagMarks`: the number of every bag on top of it). The words are
`PlannerModel.airbag…`. `com.warehousecube.app.AirbagCheck` (test sources) checks all of it in
the complete application, plans the load again and writes pictures in 3D and from above.

The loader's phone in Loading Mode: the button `loader-phone` of `LoadingScreen` opens the
dialog `PhonePanel.DIALOG` ("phone", registered by `WhScreens`).

| Class | What it is |
|---|---|
| `PhoneLink` | one per `Store` (`PhoneLink.of(store)`): switches `app.PhoneServer` on and off (`start()`, `stop()`, `running()`, `url()`, `otherUrls()`, `port()`, `error()`, `onChange`), is the server's `Desk`, and saves the offline page (`saveOffline()`). `PhoneLink.closeAll()` runs when the program stops (`MainApp.stop`) |
| `PhoneState` | `PhoneState.of(project, review, airbags)`: the document the phone is shown; `of(project, review, airbags, scan)` with what the window waits for from WarehouseCube Scan (`PhoneState.scan(id, kind, title)`). No control, no state |
| `PhonePanel` | the dialog: `phone-dialog`, the switch `phone-switch`, `phone-state`, the code `phone-qr`, `phone-url`, `phone-copy`, `phone-others`, `phone-error`, `phone-save-offline`, and the measuring card as a PDF: `phone-card-letter`, `phone-card-a4` (`PhoneLink.saveCard`) |
| `Qr` | `Qr.image(text, size)`: a QR code as a JavaFX image, black on white with its quiet zone |

Rules that keep the phone and the window one thing:

* The phone has no rules of its own. `PhoneLink.actionOf` turns a request into the action the
  control of Loading Mode sends (`confirm` → `confirm_load`; `undo` → `pallet_unload`, only for
  `LoadingModel.lastLoaded`; `problem` → `pallet_exception` with reason `hold`, only for a move
  that `Sequence.mayGoElsewhere`), and only the label and a note of at most 300 characters are
  taken from the request. The action goes through `store.whActTold(action)`, which is
  `store.whAct` with one difference: a refusal is handed to the caller (`WhOutcome(done,
  message)`) instead of being shown as a toast, so the loader reads it and the window is not
  disturbed. What was done is shown in the window as always.
* Server threads never touch the store. `Desk.act` posts to the interface thread and waits (at
  most 60 s); `Desk.state` and `Desk.version` return text that the interface thread prepared.
  The backend is called as everywhere, one call at a time.
* The document is made again when the load, the pallets, the units, the name, the review or the
  airbags of the store are other objects (`Watch.same`), which is also how a confirmation in the
  window reaches the phone. Its `version` is the start of a SHA-256 of its text.
* The words are those of Loading Mode: `PhoneState` takes every line of a move from
  `LoadingModel.Sequence`, `Labels.positionText`, `SafetyNote.TEXT` and `PlannerModel.airbag…`.
  A stack is called by `PhoneState.stackText` exactly as the Load Planner's list calls it.
  What the project does not hold is left out of the document.
* Airbags: `wh_airbags` for the approved plan with the default widths of the unit
  (`PlannerModel.airbagMinGap` / `airbagMaxGap`). A bag is `due` when every placed unit that is
  `PhoneState.nextTo` it is loaded: its footprint lies along one side of the bag's and closer than
  the smallest gap that gets a bag. `moves` are the numbers of those moves, `after` the last of
  them; a bag with nothing next to it waits for the whole load.
* `store.onProjectReplaced(listener)` tells when the project in the window is another one (new,
  opened); the link switches the page off then.

* `plan.scene` carries the look of the window's 3D view for the page: `title` (*Pallet
  status*), `colors` and `labels` by kind (`Labels.KIND_COLOR` / `KIND_LABEL`, and `deck`,
  `unverified`, `airbag`), `glass` (the kinds the window draws see-through) and `deck`, the
  height of a pallet's deck in centimetres. A step says `loose` for loose freight (no deck),
  `unverified` when it is the upper pallet of a stack nobody verified, and `top_unverified`
  when the pallet banded on it is.

The page itself is `src/main/resources/com/warehousecube/app/phone.html`: one file, plain
script without a build step, elements marked with `data-t` for looking them up from a browser
(`next-label`, `loaded`, `refusal`, `progress`, `step`, `bags-due`, `drawing`, `v-3d`, `v-top`,
`v-side`, `view3d`, `whole`, `legend`, `sheet`, `offline`, `gone`). `?theme=dark` or
`?theme=light` overrides the phone's setting, for pictures.

Its look is the window's: the colours of `theme.css` for both themes as CSS variables at the
top of the page (follow `theme.css` when it changes), the mark of `LogoMark` and the name as the
top bar writes it, the icons of `Lucide` that the window uses for the same things, and Geist.
The server puts the three font files of `ui/fonts` (regular, medium, semibold) into the page
at the place marked `/*@fonts*/` (`PhoneServer.withFonts`), which makes the page about 630 KB;
without them the page uses the phone's own type. Primary buttons are at least 56 px high, the
view buttons 48 px.

The 3D view is drawn by the page itself, without a library. `buildScene` makes faces, lines and
the boxes a tap can hit from the plan as it stands; the shade of a face is the formula of
`ui.viewer.Shade` (the same lights and tone curve), the scene colours are those of
`SceneData` for the two themes, the angle of view is the window's 32°. What is loaded and the
next move are solid (a pallet as deck and body); the rest, and airbags that are not due, are
see-through boxes drawn last, the farthest first; walls are drawn only when seen from inside;
the frame of the next move is drawn over everything. It draws with WebGL when the phone has it
and otherwise with the browser's 2D drawing (the same faces, painted box by box, the farthest
first); with neither, the view is not offered and the page opens with *Top*. `?gl=0` asks for
the 2D drawing and `?gl=none` for none, for checking. A picture is drawn only when something
changed (a finger, a new state, another size or theme), at no more than two device pixels to
one. A tap waits a third of a second for a second one (a double tap sets the view back) and
then opens what the line of sight hits first among what is drawn solid, else the nearest
see-through unit. `window.wcView` (`state()`, `where(x, y, z)`, `hit(x, y)`, `draw()`) is there
for checks from outside the page.

Measuring with the camera starts with one photo and no card (`app-notes.md`, "One photo without
the card"): `m-hold` with the field `f-hold` sets the height the phone is held at (kept on the
phone), `m-calib` finds it from an object of known size (`f-ka`, `f-kb`, `m-found`), `m-held`
and `m-change` show and reopen it, `m-photo` takes the photo, and the check screen draws the
fitted box over the photo with a handle for each corner (`m-size`, `m-problem`, `m-doubt`,
`m-refused` for a photo not taken at 1x, `m-use`). `m-card` switches to the measuring card and
`m-nocard` back.

Measuring with the card (`app-notes.md`, "Measuring from a photo"). The page has two ways in:
`measure-open` on the card of the next step and `add` in the section `add-box`; the saved
offline page has neither and says why (`no-camera`). The flow lies over the page (`measure`):
how to take the photo (`m-photo` opens the hidden file input `camera`), the photo with the
outline and four corners to drag (`photo`, `m-size`, `m-doubt`, `m-refused`, `m-use`,
`m-again`), the second face (`m-one` for one face only), the summary with the fields
`f-l`, `f-w`, `f-h`, `f-kg` (and `f-name`, `f-code`, `f-qty` for a new box), what was read on
the box (`m-weight`, `m-code`), what the plan says (`m-check`), and `m-record`. `m-type`
skips the camera. The page converts between the project's units and centimetres and kilograms
itself; the server speaks only the latter.

* A measurement is no rule of the phone either. `PhoneLink.actionOf("measure", …)` builds the
  `pallet_update` with the patch `measured` that `PalletDetail` sends, keeping a weight that
  was measured before when the phone sends none. With `check` the action is carried out by
  `Api.whApply` on a copy and only its review is told. `add_box` is `Store.addLine` with
  `Project.newLine`.
* `PhoneState.measureRefusal` says for each move whether it can be measured (`measure`,
  `measure_no` in the document): only a finished pallet that goes in by itself and is not
  loaded yet.
* Nothing is used without a tap on a button that says what it does, and the page says what the
  plan review will be before that tap.

Scan box: the size of a box from the app WarehouseCube Scan (Android, ARCore; `mobile/android`,
`docs/scan-app.md`). The window does not measure anything; it says what it waits for, and the
app sends the three sizes to the address of the loader's phone (`app-notes.md`, "Scan Box").

| Where | Controls |
|---|---|
| Freight dialog (`FreightDialog`) | the button `freight-scan` in the toolbar opens and closes the panel `freight-scan-panel` beside the table (inside the dialog: no second dialog is stacked). What a scan fills in is chosen in `freight-scan-panel-target`: the freight line a cell of which had the keyboard last (`ScanPanel.line`, named by `PhoneLink.lineTitle`), or a new freight line for every scan (`ScanPanel.newLine`). With no line in hand there is nothing to choose and `freight-scan-panel-target-text` says it |
| A pallet of the Pallets section (`PalletDetail`) | the button `pallet-scan` above the measured fields opens the panel `pallet-scan-panel` for that pallet (`ScanPanel.pallet(label)`). It closes when another pallet is shown, the pallet is loaded, or the block is folded; the block does not fold under an open panel |

`ScanPanel` (`ui.wh`, one class for both places; `new ScanPanel(store, tid)`, `open(targets)`,
`targets(targets)`, `close()`, `isOpen()`, `request()`, `onOpenChange`). The test ids of its
parts start with the id of the panel: `-target`, `-target-text`, `-state` (*Waiting for the
phone…*, then *Received at 14:32. …*), `-result` (the sentence the phone was told), `-qr`, `-url`,
`-copy`, `-error`, `-close`.

* Opening the panel switches the loader's phone on when it is off (`PhoneLink.startForScan()`)
  and says so; closing it switches it off again only then (`stopAfterScan()`). A link that was
  on stays on. `PhoneLink.start()`, the switch of the dialog, makes it the user's: it then stays on.
* One request at a time: `PhoneLink.requestScan(kind, target, title)` replaces the open one
  (`ScanRequest(id, kind, target, title)`, the id 9 random bytes), `cancelScan(id)` closes it,
  `scan()` is the open one. It is dropped when the link goes off and when another project is
  opened. A panel whose request is gone closes itself.
* The request is the member `scan` of the document, so a phone that polls sees it. The action
  `scan` is carried out by `PhoneLink` on the interface thread: `line` is `Store.updateLine`
  with the three sizes (what typing into the three cells does), `new` is `Store.addLine` with
  `Project.newLine` (*Scanned box*, *Scanned box 2*, …), `pallet` is the `pallet_update` with the
  patch `measured` that the measured fields send, through `store.whActTold`, keeping a weighed
  gross weight. The sizes pass `PhoneLink.sizeOf` like every size from a phone.
* `PhoneLink.onScan(listener)` tells what was recorded (`Scanned(request, cm, quality,
  message)`); the panel shows the message. The quality the app names is repeated in words
  (`PhoneLink.qualityText`) and nothing else: no number comes from it.
* On the page for the phone: `scan-request` (shown while the window waits, with
  `scan-request-open`), `scan-open` on the card of the next step where `measure` is true,
  `scan-add` in the section `add-box`, and the notice `no-scan-app` when the browser came back
  because the app is not installed. The buttons open the app with an `intent:` link; on a phone
  that is not Android they are disabled and say why (`…-no`). The saved offline page has none.

Checking it: `FreightCheck` and `WhCheck` open the panel in the complete application, send a
scan to the address it shows as the app would (`ScanSend`, test sources) and look at what was
filled in. No phone and no camera is part of these checks.

Checking it (test sources): `PhoneServerTest` (the server alone), `PhoneStateTest` (the
document), `PhoneLinkTest` (the real backend and a real plan over HTTP, with `PhoneBench`: a
`Store` on `ui.state.ThreadLoop`, a loop with threads of its own and no window).
`com.warehousecube.ui.wh.PhoneDemo --out DIR [--offline] [file.warehousecube]` serves a plan
without the window until it is stopped, for looking at the page in a browser.
`com.warehousecube.app.PhoneCheck --out DIR [--theme light|dark]` drives the complete
application: the button, the dialog, the code read back from its picture, a confirmation from a
phone showing in Loading Mode and one from the window showing on the phone, and the closed port
after switching off. Both need `WAREHOUSECUBE_DATA_DIR` set to a scratch folder.

Looking at them: `com.warehousecube.ui.wh.WhCheck` (test sources) drives the whole pallet
workflow against the development server, from the import of a manifest to the results, and
writes pictures `wh-<screen>[-tag]-<theme>.png`; properties `whcheck.theme` (light, dark) and
`whcheck.tag`, the window size with `warehousecube.window`. It keeps the pages the backend
writes for printing and opens no browser for them.
