# Storage notes

`com.warehousecube.io.Storage` is `src/wcapp/storage.py` of the original: the preferences, the
recent-projects list, the saved trucks and the project file format. Both programs read and
write the same files in the same places, so a user can switch between them.

## Where data lives

| What | Where |
|---|---|
| Preferences and recent list | `<data folder>\prefs.json` |
| Saved trucks | `<data folder>\trucks.json` |
| Projects | `*.warehousecube`, wherever the user saves them |

The data folder is `WAREHOUSECUBE_DATA_DIR` when that variable is set and not empty, otherwise
`%APPDATA%\WarehouseCubeApp`, otherwise `<home>\.config\WarehouseCubeApp`. It is created on
first use. The folder name stays `WarehouseCubeApp` (the original's), on purpose. The API layer
also appends to `errors.log` in this folder (`Storage.dataDir().resolve("errors.log")`).

`prefs.json` and `trucks.json` are JSON with an indent of one blank, ASCII only, written through
a temporary file `.~*.tmp` in the same folder that replaces the target in one step.
`prefs.json` holds `units`, `theme`, `viewer` (only these are kept from `setPrefs`) and
`recent` (at most 10 entries of `path`, `name`, `saved_at`). `trucks.json` is a list of
`{key, label, truck}`.

A project file is compact JSON (`","` and `":"`, ASCII only), keys in this order: `format`,
`version` (2), `name`, `units`, `trucks`, `active_truck_id`, `lines`, `settings`, `plans`,
`remaining`, `import_info`, `pallets`, `pallet_settings`, `consolidations`, `load`,
`app_version`, `engine_version`, `saved_at`. Version 1 files (no pallet keys) are opened and
become version 2.

## Public API

Constants: `PROJECT_FORMAT`, `PROJECT_VERSION` (long 2), `PROJECT_EXTENSION`,
`MAX_PROJECT_BYTES` (200 MiB), `MAX_RECENT` (10), `DEFAULT_PREFS` (unmodifiable; `defaultPrefs()`
gives a copy), `LENGTH_UNITS`, `WEIGHT_UNITS`, `PRESET_ORDER` (key and label pairs),
`APP_VERSION` ("1.1.1": the original's `wcapp.__version__`; it lives here because `io` cannot
reach `app`. The API layer should use this constant for `bootstrap`).

| Original | Java |
|---|---|
| `presets()` | `List<Map<String,Object>> presets()` |
| `data_dir()` | `Path dataDir()` |
| `write_atomic(path, data)` | `void writeAtomic(Path, byte[]) throws IOException` |
| `get_prefs()` / `set_prefs(changes)` | `getPrefs()` / `setPrefs(Map<String,Object> changes)` (null allowed) |
| `get_recent()` | `getRecent()` |
| `add_recent(path, name)` | `addRecent(String path, Object name)` |
| `remove_recent(path)` | `removeRecent(String path)` |
| `get_custom_trucks()` | `getCustomTrucks()` |
| `save_custom_truck(label, truck, key)` | `saveCustomTruck(Object label, Map<String,Object> truck, Object key)` |
| `delete_custom_truck(key)` | `deleteCustomTruck(Object key)` |
| `ProjectError` | `Storage.ProjectError extends IllegalArgumentException` (as `Planner.PlanError` does) |
| `clean_project(raw, recheck=True)` | `Cleaned cleanProject(Object raw)` / `cleanProject(Object raw, boolean recheck)` |
| `project_bytes(project)` | `byte[] projectBytes(Map<String,Object> project)` |
| `load_project_bytes(data)` | `Cleaned loadProjectBytes(byte[] data)` |

`Storage.Cleaned` is the record `(Map<String,Object> project, List<String> notices)`.
`_read_json`, `_write_json`, `_plan_ok` are package-private `readJson`, `writeJson`, `planOk`.

`label` and `key` are `Object` because the request may hold anything there: pass `p.get("label")`
and `p.get("key")` as they are. For `setPrefs` and `saveCustomTruck` pass
`Py.map(...)` of the request value; a value that is not an object then fails in the cast, where
the original fails inside the function.

## Injected dependencies: call `Storage.wire` at start-up

Opening a project (`cleanProject` with the re-check, `loadProjectBytes`) needs two steps that
belong to parts above or beside this one. They are handed in:

```java
Storage.wire(
    project -> Palletize.refresh(project),        // Storage.PalletEstimates: palletize.refresh(project)
    record -> LoadPlan.recheck(record));          // Storage.LoadPlanCheck:   loadplan.recheck(record) -> bool
```

Until `wire` has been called, a re-check throws `IllegalStateException`. Saving
(`projectBytes`), the preferences, the recent list and the saved trucks need neither.
`Planner`, `Presets`, `Values`, `Warehouse` (`normalize`, `account`) and `Engine.ENGINE_VERSION`
are called directly.

Package-private hooks for tests only: `Storage.environment`, `Storage.clock`,
`Storage.randomHex`.

## What is thrown

* `Storage.ProjectError`: the file is not a usable project; the message is for the user
  (a user error in the API layer, like `PlanError`).
* `Planner.PlanError` from `saveCustomTruck` ("Give the saved truck a name.", or the first truck
  problem).
* `IOException` from `writeAtomic`. The original's API turns its `OSError` into
  "The file could not be saved: ...". Writes of `prefs.json` / `trucks.json` throw
  `UncheckedIOException` (the original lets the `OSError` through as an unexpected error).
* Hostile values where the original fails with an internal error (`TypeError`,
  `AttributeError`, `OverflowError`: `"plans": 5`, `"remaining": true`, an `active_truck_id` that
  is a list, a count of `Infinity`, `prefs.json` holding a list, ...) fail here too, with
  `ClassCastException`, `NullPointerException`, `ArithmeticException` or `Values.Refused`.
  `projectBytes` on a project with a NaN or an infinity throws `Json.NotRepresentable`
  (the original: `ValueError`).

## Known differences from the original

1. A stored plan whose `lines` are not records (`"lines": "abc"`): the original fails with an
   internal error (`AttributeError`); here the plan is left out with the notice for unreadable
   plans. `Planner` reports wrong kinds of values with one exception type, so the two cannot be
   told apart from here.
2. Stored plans with a NaN or infinite coordinate do not come out as in the original, because of
   what happens below `Storage`: `Py.general` throws for NaN and infinity (the original writes
   `nan`/`inf` into the instruction text and marks the plan invalid), and the engine's checker
   accepts a NaN position that the original's refuses (the original leaves the plan out). Four
   reference cases are skipped for this (`StorageCasesReferenceTest.WAITING_FOR_THE_PLAN_CHECK`)
   and start to count as soon as they come out right.
3. The full path stored in the recent list: the original asks Windows for the final path, which
   turns a mapped network drive into its `\\server\share` form and follows junctions. Java's
   `toRealPath` follows symbolic links and restores the spelling of names but keeps the drive
   letter. For files on a mapped drive the two programs therefore store different texts for
   the same file (both open it; the file may be listed twice after switching programs).
4. `util.Json` accepts some text the original's reader refuses. `Storage` checks the two cases
   found by the reference tests itself before parsing (control characters inside a text,
   numbers with leading zeros).

## Reference tests

`parity/make_io_storage_golden.py` writes `src/test/resources/golden/io/storage/`:
`presets.json`, `projects/` (26 real project files with what opening gives and the bytes saving
gives), `cases.json` (312 small damaged, foreign and hostile files through three entry points),
`folder.json` (5 sequences, 136 calls, with the bytes of `prefs.json` and `trucks.json` after
every step). The clock and the random identifiers are fixed on both sides, so nothing is ignored
in the comparison.

Every opening is recorded twice: `full` (the unchanged original) and `plain` (the two injected
steps replaced by fixed stand-ins). The tests run `plain` now. The `full` tests look for
`com.warehousecube.core.Palletize.refresh` and `com.warehousecube.core.LoadPlan.recheck` and are
skipped until both exist; `full` differs from `plain` for 4 project files and 13 cases.

`parity/check_io_storage_cross.py` with `StorageCrossCheck` (test sources) is the two-way check
done for real: each program reads the data folder and the project files the other wrote. How to
run it is at the top of the script.
