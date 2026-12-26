# Installing WarehouseCube

WarehouseCube runs on Windows 10 and Windows 11, 64-bit. Every download carries its own Java
runtime; nothing else has to be installed, and no internet connection is needed to run it.

Downloads: <https://github.com/Dukaduka123/WarehouseCubeJava/releases>

| File | What it is |
|---|---|
| `WarehouseCube-Setup.exe` | Installer |
| `WarehouseCube.exe` | The whole program in one file; nothing is installed |
| `WarehouseCube-Portable.zip` | The program folder, zipped |
| `WarehouseCube-Excel-Template.xlsx` | An empty freight list to fill in |
| `SHA256SUMS.txt` | Checksums of the files above |

All three forms are the same program and use the same settings and project files.

## Before the first start: check the download

The files are not digitally signed. You can check that a download is the file that was
published by comparing its checksum with the line for it in `SHA256SUMS.txt`:

```powershell
Get-FileHash .\WarehouseCube-Setup.exe -Algorithm SHA256
```

The value printed must be the same as in `SHA256SUMS.txt` (upper and lower case do not matter).

## The installer: `WarehouseCube-Setup.exe`

1. Start `WarehouseCube-Setup.exe`. If Windows SmartScreen shows "Windows protected your PC",
   see [Troubleshooting](#windows-protected-your-pc-smartscreen).
2. Choose the folder, or keep the one proposed. The program is installed for the current user;
   the proposed folder is inside your own user profile.
3. Finish the installer.

The installer creates:

- a desktop shortcut **WarehouseCube**;
- a Start Menu entry **WarehouseCube**;
- the file association for `.warehousecube` project files ("WarehouseCube project"): a double
  click on a project file starts the program and opens it;
- an entry under *Settings → Apps → Installed apps* for uninstalling.

The installed folder also holds `app\examples\WarehouseCube-Excel-Template.xlsx` and
`app\examples\example-freight.xlsx`.

## The single file: `WarehouseCube.exe`

Put the file anywhere (the desktop, a USB stick, a network share) and start it. Nothing is
installed and no shortcut or file association is made.

How it works: the file carries the program and its Java runtime as an archive. At the first
start of a version it unpacks them into `%LOCALAPPDATA%\WarehouseCube-SingleFile\program\` and starts the
program from there; that first start takes longer. Later starts of the same version use the
unpacked copy. When a newer version is started, the copies of earlier versions are removed (as
far as they are not running at that moment).

A project file can be handed to it: drag a `.warehousecube` file onto `WarehouseCube.exe`, or

```
WarehouseCube.exe "C:\loads\monday.warehousecube"
```

## The portable folder: `WarehouseCube-Portable.zip`

1. Unzip the archive anywhere you may write. It contains one folder, `WarehouseCube`.
2. Start `WarehouseCube.exe` in that folder.

Keep the folder together: `WarehouseCube.exe` needs the `app` and `runtime` folders beside it.
Nothing is installed and nothing is written outside the folder except the settings described
below. To remove it, delete the folder.

## Updating

- **Installer:** run the newer `WarehouseCube-Setup.exe`. The installer is built with a fixed
  upgrade code so that a newer version replaces the installed one. As this is the first release,
  an update from one version to the next has not been tried yet; if the old version is still
  listed afterwards, uninstall it under *Settings → Apps*.
- **Single file:** replace `WarehouseCube.exe` with the newer one.
- **Portable folder:** delete the old folder and unzip the new archive.

Close the program before updating. Settings, saved trucks and projects are not touched by an
update: they are kept outside the program folder.

## Uninstalling

- **Installer:** *Settings → Apps → Installed apps → WarehouseCube → Uninstall*. This removes the
  program and what the installer created.
- **Single file:** delete `WarehouseCube.exe` and, to remove the unpacked copy, the folder
  `%LOCALAPPDATA%\WarehouseCube-SingleFile\program`.
- **Portable folder:** delete the folder.

None of these removes your settings or your projects. To remove the settings as well, delete the
folder `%APPDATA%\WarehouseCubeApp` (see below, and mind that the earlier application uses the
same folder).

## Where settings and projects live

| What | Where |
|---|---|
| Projects | `*.warehousecube` files, wherever you save them |
| Display units, theme, 3D view options, list of recent projects (at most 10) | `%APPDATA%\WarehouseCubeApp\prefs.json` |
| Trucks saved with *Save for future use* | `%APPDATA%\WarehouseCubeApp\trucks.json` |
| Fault log | `%APPDATA%\WarehouseCubeApp\errors.log` |

`%APPDATA%` is usually `C:\Users\<you>\AppData\Roaming`; paste `%APPDATA%\WarehouseCubeApp` into
the address bar of File Explorer to open the folder. It is created at the first start.

The folder is named `WarehouseCubeApp`, not `WarehouseCube`, on purpose: it is the data folder
of the original WarehouseCube application. Both programs read and write the same `prefs.json` and
`trucks.json` and the same project files, so both can be installed side by side and used in
turn, and a project saved by one opens in the other. (For project files on a mapped network
drive the two programs write the path differently into the recent list, so such a file may be
listed twice after switching programs. Both entries open it.)

To keep the data somewhere else, set the environment variable `WAREHOUSECUBE_DATA_DIR` to a
folder before starting the program.

Project files are plain JSON text. A project is limited to 200 MiB.

## Opening `.warehousecube` files

- With the installer: double-click the file.
- In the program: *Open* (Ctrl+O), the recent-projects menu beside it, or drop the file on the
  window.
- From a command line or a shortcut: give the file as the first argument,
  `WarehouseCube.exe "C:\loads\monday.warehousecube"`.
- Without the installer you can make the association yourself: right-click a `.warehousecube`
  file, *Open with → Choose another app*, pick `WarehouseCube.exe` and tick *Always*.

When a project is opened, its stored plans are checked again. A plan that no longer passes is
shown as invalid; a file that is damaged, from another program or from a newer version is refused
with a message that says why.

## Troubleshooting

### "Windows protected your PC" (SmartScreen)

The executables are not code-signed, so Windows does not know the publisher. The warning means
exactly that, not that something harmful was found. Compare the file with `SHA256SUMS.txt` as
described above, then choose *More info* → *Run anyway*. Do not switch off SmartScreen or
antivirus protection.

### The program does not start

- A message box "WarehouseCubeApp could not start." (or, from the single file, "WarehouseCube
  could not start.") names the reason. The full details of a start-up fault are appended to
  `%APPDATA%\WarehouseCubeApp\errors.log` under the heading `--- start-up`.
- The single file needs to write to `%LOCALAPPDATA%\WarehouseCube-SingleFile\program` at its first start.
  If that folder is damaged (for example because unpacking was interrupted), delete it and start
  the file again.
- The portable folder must be complete (`WarehouseCube.exe`, `app`, `runtime`). Unzip the
  archive again rather than copying single files out of it.

### Something went wrong while working

A message that starts with "Something went wrong inside the application:" or "The request could
not be handled:" is a fault of the program, not of your data. Each such fault is appended to
`%APPDATA%\WarehouseCubeApp\errors.log` with the time, the name of the operation and the
technical details. Send that file along when you report the problem; read it first, as the
details can quote file paths and values of the request that failed.

Messages without those beginnings (a file that cannot be read, a truck with a problem, a pallet
that cannot be loaded out of turn) are answers about your data and say what to do.

### The 3D view is empty or says it could not start

The view needs working 3D graphics. If the message "The 3D view could not start: this computer
has no working 3D graphics" appears, update the graphics driver. Remote desktop sessions and
virtual machines without 3D support may show the same message. The results, the loading
instructions and the exports still work; only a picture of the view cannot be saved then ("The
3D view is not available, so there is no picture to save.").

### A file cannot be saved

"The file could not be saved: … Check that it is not open in another program and that you may
write to that folder." Close the file in Excel or the PDF viewer, or save under another name or
in another folder.

### Printing

Printed pages (loading instructions, pallet labels, transfer lists, pallet loading steps) are
opened in the system's default web browser, where the print dialog comes up. If nothing happens,
check that a default browser is set in Windows. The page is a temporary file and is removed when
the program closes.

### Large loads

The program runs with at most 2 GB of memory for its own data. Limits that apply to every
project: 50,000 units per optimization, 100,000 units per freight line, 20,000 rows per imported
sheet, a 60 MB import file, 2,000 pallets.

### Checking an installation: the self-test

Every executable can test itself from end to end without opening a window. It works in a
temporary folder and does not touch your settings or projects:

```powershell
Start-Process -Wait .\WarehouseCube.exe -ArgumentList '--self-test', "$env:TEMP\wc-selftest.json"
Get-Content "$env:TEMP\wc-selftest.json"
```

The result file lists every step with `"ok": true` or `false`: start-up, the program's files,
reading the Excel template, importing its four records, the reader for old `.xls` workbooks, a
Quick optimization, the independent checks of the plan, saving and reopening the project, the
PDF, Excel and CSV reports, then pallets: statuses and totals, a consolidation proposed, approved,
carried out and confirmed with every box accounted for, a pallet loading plan approved, the first
pallet confirmed as loaded, saving and reopening, and the pallet workbook. The first line of the
file, `"ok"`, is the overall result; the exit code is 0 when everything passed and 1 otherwise.

The release build runs this self-test on the program folder and on the single-file executable
before they are published.

A second switch, `--window-test OUT.json`, opens the real window, checks that the interface
loaded and that the computer can draw 3D scenes, writes the findings and closes the window again.
