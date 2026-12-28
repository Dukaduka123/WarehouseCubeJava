# The application layer (`com.warehousecube.app`)

What turns the planner, the importer, the storage and the reports into one program: the API the
interface calls, the background jobs, the program's entry point, its self-test and the development
server.

| Class | What it is |
|---|---|
| `Backend` | the one method the interface calls: `String call(String method, String paramsJson)` |
| `Api` | the backend: 32 methods (the 30 of the earlier application, `wh_airbags` and `phone_page`), every answer a JSON object with `ok` |
| `Args` | reading the parts of a request (what is missing, what is of the wrong kind) |
| `Jobs`, `Jobs.Job` | optimizations and pallet jobs in the background, with progress and cancellation |
| `Desktop`, `FxDesktop` | the system's file dialogs, as the API sees them, and on the JavaFX window |
| `Launcher` | `main`: arguments, the window, what happens when start-up fails |
| `SelfTest` | the whole backend end to end without a window (`--self-test`) |
| `WindowTest` | the check in the real window (`--window-test`) |
| `DevServer` | the backend over HTTP on 127.0.0.1, for development |
| `PhoneServer` | the page for the loader's phone over HTTP in the local network, while the user has it switched on |

## How the program starts

`com.warehousecube.app.Launcher` is the main class (the pom's `main.class`).

```
WarehouseCubeApp.exe                          start the application
WarehouseCubeApp.exe load.warehousecube       start and open that project
WarehouseCubeApp.exe --self-test OUT.json     run the backend end to end, no window; exit code 0 or 1
WarehouseCubeApp.exe --window-test OUT.json   open the window, check that the interface loaded, close; 0 or 1
```

A normal start makes `new Api(true)` (desktop mode), gives it the window's file dialogs
(`api.setWindow(new FxDesktop())`), names the project file to open (`api.setStartupProject(path)`:
the first argument, when it does not start with `-` and is a file; `bootstrap` hands it to the
interface as `startup_project`) and calls `MainApp.launchWith(api, args)`, which returns when the
window has been closed. Then the jobs are stopped (`api.shutdown()`) and the process ends with 0.
The window itself (1440 by 900, maximized, never below 1180 by 700, the question before closing
with unsaved changes) is `MainApp`'s.

Nothing is printed: the installed program has no console. When start-up fails, the stack trace is
appended to `errors.log` in the data folder under the heading `--- start-up`, a message box says
"WarehouseCubeApp could not start." with the reason, and the exit code is 1. Faults inside a call
are appended to the same `errors.log` (heading: time and method) and answered as
`{"ok": false, "error": ...}`.

The data folder is `%APPDATA%\WarehouseCubeApp`, or the folder named by `WAREHOUSECUBE_DATA_DIR`
(`Storage.dataDir()`); `Storage.useDataDir(folder)` moves it for the rest of the run, which is how
the self-test and the tests keep away from the user's preferences.

No browser runtime is needed, so the start-up check for one (exit code 2 with a message box) is
gone.

### `--window-test OUT.json`

Opens the window at 1440 by 900 (not maximized), looks once a second for up to a minute until the
start-up answer has arrived and the Optimize button is there, writes the result and closes the
window:

```json
{"ok": true, "ready": true, "optimize": true, "canvas": true, "webgl": true,
 "title": "...", "text": "first 300 characters shown", "app_version": "1.1.1"}
```

`ready`: the interface has the backend's start-up answer. `optimize`: the button with the test id
`optimize-button` exists. `canvas`: the 3D view is in the window. `webgl`: this computer can draw
3D scenes. `ok` is `ready && optimize && webgl`.

Not checked here: that the system's "Save as" dialog opens (the former check opened it and closed
it again through the system's window list, which needs native calls this program does not have).
The result has no `save_dialog` and no `webview2` entry.

### `--self-test OUT.json`

`SelfTest.run(out)`: a temporary folder holds everything (data folder, exported files, projects).
The steps, in order: start-up answer; the interface's files are in the program; read the Excel
template; import its four records; the reader for old `.xls` workbooks is there; start a Quick
optimization; it finishes with one plan; the plan passed the independent checks; save and reopen
the project; PDF, Excel and CSV reports; then pallets: statuses and totals, a consolidation proposed
by the background job, approved, carried out and confirmed with every box accounted for, a pallet
loading plan from the background job, approved, the first pallet confirmed as loaded, save and
reopen, the pallet workbook.

```json
{
 "ok": true,
 "app_version": "1.1.1",
 "frozen": true,
 "steps": [
  {"step": "bootstrap", "ok": true, "detail": "app 1.1.1, engine ..."}
 ]
}
```

`frozen` says whether this is the packaged program. `scripts/build.ps1` runs every executable it
builds with `--self-test`, prints the steps and fails the build unless `ok` is true and the exit
code 0. From the build folder:

```
java -cp "target/classes;target/lib/*" com.warehousecube.app.Launcher --self-test out.json
```

## The API

`api.call(method, paramsJson)` never throws. `paramsJson` is a JSON object (nothing, or blank
text, is an empty one); the answer is JSON text, `", "` and `": "` between the parts, ASCII only.

* A method that does not exist, or one whose name starts with `_`: `Unknown method 'name'.`
* What the user can do something about (`Planner.PlanError`, `Importer.ImportFailure`,
  `Storage.ProjectError`): `{"ok": false, "error": the message}`.
* A request that cannot be handled as it is (a part is missing, a value cannot be read as what it
  should be, the text is not JSON, the parameters are not an object): `The request could not be
  handled: <what>.` — `Api.badRequest(Throwable)` says which failures count as this.
* Anything else: `Something went wrong inside the application: <what>`.

The last two are also written to `errors.log`. The words after the colon are the runtime's own for
failures the code does not word itself.

One call at a time works on the import sessions (a lock); everything else works on what the request
brings and on the files of the data folder. `job_status` and `job_cancel` never wait for a job.

State the API keeps: the open imports (at most four; the oldest is closed), the jobs, the unsaved
flag (`set_dirty`; `Api.dirty()`), the project to open at start-up, the output folder.

### Where files go: `Desktop`

```java
interface Desktop {
    String saveDialog(String filename, List<String> types);   // null or "": the user closed the dialog
    String openDialog(List<String> types);
}
```

`types` are written `"PDF document (*.pdf)"`, `"All files (*.*)"`. Every method that writes a file
(`project_save`, `export_pdf`, `export_xlsx`, `export_csv`, `export_png`, `export_pallets_xlsx`,
`template`) goes through one place:

1. a `path` in the request (only `project_save` has one) is written to as it is;
2. otherwise, in desktop mode with a window, the save dialog is asked, with the cleaned-up default
   name; the ending is added when the chosen name does not have it; a closed dialog answers
   `{"ok": true, "cancelled": true}`;
3. otherwise the file goes to the output folder (`new Api(false, folder)`) and the answer also has
   `"download": "/api/file/<name>"`; without an output folder: `There is nowhere to save the file.`

Files are written next to the target and moved into place. A failure answers `The file could not
be saved: <the system's reason>. Check that it is not open in another program and that you may
write to that folder.`

`project_open` without a `path` asks the open dialog in desktop mode and otherwise answers `Choose
a project file to open.` A file that cannot be read is taken off the recent list.

`FxDesktop` shows a `FileChooser` on the application's window. The backend is called from
background threads; the dialog is shown on the JavaFX thread and the calling thread waits for the
answer.

## Jobs

`optimize_start` and `wh_job_start` (`kind`: `consolidate` or `load_plan`) prepare the request on
the calling thread — everything that can be refused with a message is refused there, before a job
exists — and then start a `Jobs.Job`: one daemon thread that runs `Jobs.run(job, emit)`.

* `Jobs.prepare(request)` → `{settings, trucks, lines, keep, hash}`, or for the pallet jobs
  `{kind, project, request, keep: null, lines: [], settings, trucks: []}`.
* `Jobs.run(job, emit)` → the result. It reports through `emit(kind, payload)`:
  `progress` `{stage, fraction, plan, truck, trucks}` and `truck_done` `{plan}`.
  One truck: the plan. Several (`planning: "multi"`): truck after truck with what the trucks before
  left; `auto_allocate` adds copies of the truck named by `auto_truck_id` (the last one without it)
  until everything is loaded, `max_trucks` is reached or another truck would take nothing.
  `keep`: the search goes around the locked units of an earlier plan.
* `job_status` → `{ok, job_id, state, progress, stage, elapsed_s, best, error, result}`;
  `state` is `running`, `done`, `cancelled` or `error`. While it runs, `progress` and `stage` follow
  the events and `best` describes the best checked plan so far (`truck`, `cube_utilization`,
  `loaded_units`, `total_units`). Afterwards `progress` is 1.0 and `stage` the state's name.
* A fault inside a job ends it with `state: "error"` and `The optimization stopped because of an
  internal error: <what>`; the stack trace is kept in `Job.trace()`.
* Starting a job cancels every job that still runs. The newest four jobs can be asked about;
  older ones answer `That optimization is no longer available.`

### Cancelling

`job_cancel` answers at once: the state becomes `cancelled` under the job's lock and the result is
fixed then — for an optimization the trucks that were finished plus the best checked plan of the
truck being planned, what those leave, and `Optimization cancelled. The best checked plan found so
far was kept.` (or `No plan had been found yet.`); for a pallet job `Cancelled. Nothing was
changed.` What the search reports after that is dropped, and a result it still reaches is
discarded.

The search itself stops cooperatively. The job's thread is a `Py.Stoppable`; `job_cancel` and
`Api.shutdown()` call `stopWork()` on it. Every search reads the clock through `Py.perfCounter()`
to keep its time limit, and on a stopped thread that call throws `Py.Stopped` (an `Error`, so no
`catch (Exception)` on the way swallows it), which unwinds to the job's thread and ends it. The
same happens when the search reports progress to a job that is no longer running. Nothing is
interrupted or killed, so no lock is left held and no file half written.

The thread has a 64 MB stack, as the searches recurse deeply on large loads.

## The development server

```
java -cp "target/classes;target/lib/*" com.warehousecube.app.DevServer [--port 8765] [--out DIR] [--static DIR]
```

Not part of the desktop program, which opens no port of its own accord (see "The loader's phone"
below for the one a user can switch on). It listens on 127.0.0.1 only.

* `POST /api/call/<method>`, body: the parameters as JSON (none: `{}`) → 200 and the answer.
* `GET /api/file/<name>` → a file of the output folder (`--out`, default `warehousecubeapp-dev` in
  the temporary files), with `Content-Disposition: attachment; filename="<name>"`. Only the last
  part of the address counts as the name.
* With `--static DIR`, every other `GET` is a file of that folder, or its `index.html`.
* A request with an `Origin` header whose host is neither `127.0.0.1` nor `localhost` → 403.
  Unknown addresses → 404. Every answer has `Content-Type`, `Content-Length` and
  `Cache-Control: no-store`.

It prints one line, `WarehouseCubeApp dev server on http://127.0.0.1:8765  (exports: <folder>)`, and
runs until the process is stopped. In code: `new DevServer(port, out, staticFolder)` (`port` 0: any
free port, see `port()`), `start()`, `stop()`.

## The loader's phone

`PhoneServer` serves one page to phones in the local network so that a loader can follow the
approved plan and confirm pallets there. It is not the development server and shares nothing
with it: it knows nothing of `Api`. Everything it says and does comes from a `PhoneServer.Desk`
that the interface gives it (`ui.wh.PhoneLink`, see `ui-guide.md`):

```java
interface Desk {
    String state();                                             // the plan for the phone, JSON text
    String version();                                           // changes whenever state() does
    Map<String, Object> act(String what, Map<String, Object> request);   // {"ok": true, "message"} or {"ok": false, "error"}
}
```

`new PhoneServer(desk)` listens on every address of the computer, on a free port; `start()`,
`stop()` (the port is closed at once), `running()`, `port()`, `token()`, `path()`
(`/l/<token>/`), `url(host)`. The token is 16 random bytes from `SecureRandom` as 22 URL-safe
characters, new for every server, and is compared in constant time.

| Request | Answer |
|---|---|
| `GET /l/<token>/` | the page (`phone.html` beside the class: one file, styles and script inside, no request to anywhere else; the program's type, the three Geist files of `ui/fonts`, is put into it as `data:` addresses when it is first asked for, see `PhoneServer.withFonts`) |
| `GET /l/<token>` | 302 to the address with the stroke at its end |
| `GET /l/<token>/state` | `desk.state()` |
| `GET /l/<token>/state?v=<version>` | `{"ok": true, "unchanged": true, "version": …}` while `desk.version()` is that one, else `desk.state()` |
| `POST /l/<token>/confirm`, `undo`, `problem` | body: a JSON object of at most 4,096 bytes (`MAX_BODY`) → `desk.act(name, body)` with `"state": desk.state()` added. A larger body: 413; a body that is no JSON object: 400; neither reaches the desk |
| one of these addresses with another method | 405 |
| anything else, and everything without the right token | 404 with an empty body |

Every answer has `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`,
`Referrer-Policy: no-referrer` and a `Content-Security-Policy` that allows the page only its own
inline style and script, fonts and pictures from `data:` addresses inside the page, and requests
to the address it came from. A fault of the desk is
answered with 500 and `The desktop program could not answer.`, never with its text. There is no
file serving and no path that leads to a method of `Api`. Four daemon threads (`loader-phone`)
answer; `desk.act` may take as long as the action takes.

`PhoneServer.addresses()` lists the IPv4 addresses of this computer in a local network
(10.x, 172.16–31.x, 192.168.x), the one the system routes outward through first and adapters
that look virtual last. To find the first it opens a UDP socket towards 192.0.2.1 and reads the
local address; nothing is sent.

`PhoneServer.offlinePage(stateJson)` is the same page with a plan in it (in the element
`<script id="embedded" type="application/json">`, every `<` written as `\u003c`); the page then
asks no server and keeps its ticks in the phone's `localStorage`. The API method `phone_page`
(`{"state": the document}`) saves it through "Where files go" above, as
`<project name> - loading on the phone.html`, and answers like every method that saves a file.
Without a document: `There is no plan to save for the phone.`

The packaged runtime needs the module `jdk.httpserver` (`scripts/build.ps1`). The QR code of
the address is drawn with `com.google.zxing:core` (Apache License 2.0), in `ui.wh.Qr`.

## Reference tests

`parity/make_app_api_golden.py` drives the reference application's API through scripted sessions
and writes every call with its complete answer to `src/test/resources/golden/app/<session>.json.gz`
(the header of the script says how to run it and what a session file holds).

| Session | What it covers |
|---|---|
| `basics`, `nowhere` | start-up, unknown methods, parameters that are not JSON or not an object, the unsaved flag, preferences, saved trucks, one truck's check, templates; a backend without an output folder |
| `freight` | checks of freight records and fingerprints, with every kind of unusable input |
| `import` | workbooks and CSV files through preview and commit, units, sheets, column mapping, overrides, tokens, base64 in all its broken forms, the limit of four open imports |
| `optimize` | every mode and objective, rules, plans checked again after edits, the ways a unit may be turned, re-optimizing around locked units, every refusal, the jobs that can still be asked about |
| `multi` | several trucks in order, automatic allocation, its limits |
| `project` | saving, opening (damaged, foreign, newer, unreadable files), the reports and printable pages, the picture of the trailer |
| `desktop` | the same with scripted file dialogs: endings added, dialogs closed, paths given |
| `pallets`, `manifest` | every pallet action, consolidation with every strategy, the loading plan, approval, loading confirmations, the pallet workbook and printable pages; a manifest from a file |
| `cancel` | jobs stopped before they have a plan, by a cancel and by the next job |
| `jobs` | `Jobs.prepare` and `Jobs.run` directly, with every event |

`ApiSessionsTest` replays them (`ApiReplay`, `Matching`); `JobsReferenceTest` does the `jobs` file.
Numbers are compared exactly. Not compared literally, because they differ from run to run: random
identifiers (matched one to one where they first appear), time stamps, `runtime_s`, `elapsed_s` and
the seconds named in a search's closing sentence. Where the reference answered with a fault it does
not word itself, the kind of answer must be the same and the words behind it are listed in
`<build folder>/app-fault-wordings.txt` when they differ. Saved files are compared too: projects as
documents, CSV as text, workbooks through the reports' own description (`ReportDescriptions`), PDF
by pages, page sizes, pictures per page and text.

Every optimization in the sessions has a time limit far above what it needs, so the searches end by
themselves; the script refuses to record a plan whose search was cut short.

`wh_airbags` (the airbags of a pallet loading plan, see `loadplan-notes.md`) is not in the
sessions: the earlier application has no such method. `ApiAirbagsTest` covers it.

Further tests: `ApiCancelTest` (a long Maximum Cube search stopped while it runs),
`ApiLargeLoadTest` (10,000 units; other calls answer while the optimization runs), `SelfTestTest`,
`LauncherTest`, `ApiDevServerTest`.
