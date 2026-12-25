"""Two-way check of the stored files between the original application and this one, done for
real: each program reads what the other wrote.

    WORK=$(mktemp -d)
    WAREHOUSECUBE_DATA_DIR=$WORK/pydata PYTHONPATH=../WarehouseCubeApp/src \
        ../WarehouseCubeApp/.venv/Scripts/python.exe parity/check_io_storage_cross.py prepare $WORK
    java -cp "target-storage/classes;target-storage/test-classes" com.warehousecube.io.StorageCrossCheck $WORK
    WAREHOUSECUBE_DATA_DIR=$WORK/javadata PYTHONPATH=../WarehouseCubeApp/src \
        ../WarehouseCubeApp/.venv/Scripts/python.exe parity/check_io_storage_cross.py verify $WORK

``prepare`` (the original): fills ``pydata`` (preferences, recent list, saved trucks) and saves
every reference project to ``pyproj``, with what it gets when it opens its own files.
The Java half reads ``pydata``, opens ``pyproj``, saves to ``javaproj`` and fills ``javadata``.
``verify`` (the original): the Java program read ``pydata`` as the original does; the original
reads ``javadata`` as the Java program does; the Java program opened the original's projects to
the same documents; and the original opens the projects the Java program saved to the same
content, whose bytes differ from the original's own only in the time of saving.

Opening is compared with the stand-ins for the pallet estimates and the pallet loading plan
check that the Java half uses, and the projects saved by Java are also opened by the unchanged
original.
"""

from __future__ import annotations

import json
import os
import re
import sys
from pathlib import Path

sys.dont_write_bytecode = True
HERE = Path(__file__).resolve().parent
GOLDEN = HERE.parent / "src" / "test" / "resources" / "golden" / "io" / "storage" / "projects"

if not os.environ.get("WAREHOUSECUBE_DATA_DIR"):
    sys.exit("Set WAREHOUSECUBE_DATA_DIR first (see the top of this file).")

from wcapp import loadplan, palletize, storage  # noqa: E402

REAL = (palletize.refresh, loadplan.recheck)


def hooks(plain: bool):
    if plain:
        palletize.refresh = lambda project, labels=None: 0
        loadplan.recheck = lambda record: record.get("test_recheck") != "fail"
    else:
        palletize.refresh, loadplan.recheck = REAL


def answers() -> dict:
    return {"prefs": storage.get_prefs(), "recent": storage.get_recent(), "custom_trucks": storage.get_custom_trucks()}


def text(value) -> str:
    """Exact: 1 and 1.0 are different, and so is the order of keys."""
    return json.dumps(value)


def prepare(work: Path):
    files = work / "files"
    files.mkdir(parents=True, exist_ok=True)
    (files / "exists.warehousecube").write_bytes(b"{}")
    van = {"id": "t-pup_28", "name": "x", "preset": None, "verified": True, "length_cm": 833.12, "width_cm": 251.46,
           "height_cm": 269.24, "max_payload_kg": 10205.83, "door_width_cm": 238.76, "door_height_cm": 264.16}
    box = {"length_cm": 792.48, "width_cm": 243.84, "height_cm": 243.84, "max_payload_kg": 4535.92, "note": "Liftgate",
           "axle_count": 2, "structures": [{"name": "Wheel box", "kind": "obstruction", "x_cm": 300, "y_cm": 0, "z_cm": 0,
                                            "length_cm": 90, "width_cm": 30, "height_cm": 25}]}
    storage.set_prefs({"units": {"length": "mm", "weight": "kg"}, "theme": "system", "bogus": 1,
                       "viewer": {"labels": False, "opacity": 0.5, "title": "Qu\u00e9bec \U0001F69A", "camera": [1, 2.5, None]}})
    for n in range(12):
        storage.add_recent(str(files / f"load-{n:02d}.warehousecube"), f"Load {n} \u2013 \u00fc")
    storage.add_recent(str(files / "EXISTS.warehousecube"), "Exists")
    storage.remove_recent(str(files / "load-11.warehousecube"))
    storage.save_custom_truck("Our reefer", van, None)
    key = storage.save_custom_truck("City box \u00fc", box, None)[1]["key"]
    storage.save_custom_truck("City box, renamed", box, key)
    storage.save_custom_truck("Own key", van, "my-key")
    (work / "py_answers.json").write_text(text(answers()), encoding="utf-8")

    hooks(True)
    out = work / "pyproj"
    out.mkdir(exist_ok=True)
    n = 0
    for entry in json.loads((GOLDEN / "index.json").read_text(encoding="utf-8")):
        try:
            project, _ = storage.load_project_bytes((GOLDEN / entry["file"]).read_bytes())
        except storage.ProjectError:
            continue
        stem = Path(entry["file"]).stem
        data = storage.project_bytes(project)
        (out / f"{stem}.warehousecube").write_bytes(data)
        project, notes = storage.load_project_bytes(data)
        (out / f"{stem}.opened.json").write_text(text({"project": project, "notes": notes}), encoding="utf-8")
        n += 1
    print(f"prepared: data folder {work / 'pydata'}, {n} projects saved by the original")


def without_time(data: bytes) -> bytes:
    return re.sub(rb'"saved_at":"[^"]*"\}$', b'"saved_at":""}', data)


def verify(work: Path) -> int:
    failures = []

    def check(what, ok, detail=""):
        print(("  ok    " if ok else "  FAIL  ") + what + (": " + detail if detail and not ok else ""))
        if not ok:
            failures.append(what)

    # 1. the Java program read the original's data folder
    mine = json.loads((work / "py_answers.json").read_text(encoding="utf-8"))
    theirs = json.loads((work / "java_reads.json").read_text(encoding="utf-8"))
    for key in mine:
        check(f"Java reads the original's {key} ({len(mine[key])} entries)", text(mine[key]) == text(theirs[key]),
              f"original {text(mine[key])[:300]} / java {text(theirs[key])[:300]}")

    # 2. the original reads the data folder the Java program filled (WAREHOUSECUBE_DATA_DIR points at it)
    assert Path(os.environ["WAREHOUSECUBE_DATA_DIR"]).resolve() == (work / "javadata").resolve()
    theirs = json.loads((work / "java_answers.json").read_text(encoding="utf-8"))
    mine = answers()
    for key in mine:
        check(f"the original reads Java's {key} ({len(mine[key])} entries)", text(mine[key]) == text(theirs[key]),
              f"original {text(mine[key])[:300]} / java {text(theirs[key])[:300]}")
    check("Java's data folder holds only the two files",
          sorted(p.name for p in (work / "javadata").iterdir()) == ["prefs.json", "trucks.json"])
    # and the original goes on working in that folder
    before = len(storage.get_custom_trucks())
    storage.set_prefs({"theme": "light"})
    storage.add_recent(str(work / "files" / "exists.warehousecube"), "Added by the original")
    check("the original writes on in Java's data folder",
          storage.get_prefs()["theme"] == "light" and storage.get_recent()[0]["name"] == "Added by the original"
          and len(storage.get_custom_trucks()) == before and storage.get_prefs()["units"] == theirs["prefs"]["units"])

    # 3. projects: the original's files opened by Java, Java's files opened by the original
    names = sorted(p.name for p in (work / "pyproj").glob("*.warehousecube"))
    same_doc = same_bytes = same_open = same_open_full = 0
    for name in names:
        stem = Path(name).stem
        own = (work / "pyproj" / f"{stem}.opened.json").read_text(encoding="utf-8")
        java = (work / "java_opened" / f"{name}.json").read_text(encoding="utf-8")
        ok = text(json.loads(own)) == text(json.loads(java))
        same_doc += ok
        if not ok:
            check(f"{stem}: Java opens the original's file to the same document", False)
        a, b = (work / "pyproj" / name).read_bytes(), (work / "javaproj" / name).read_bytes()
        ok = without_time(a) == without_time(b)
        same_bytes += ok
        if not ok:
            check(f"{stem}: the file Java saved has the original's bytes (but for the time)", False)
        for plain in (True, False):
            hooks(plain)
            x = storage.load_project_bytes(a)
            y = storage.load_project_bytes(b)
            ok = text(x) == text(y)
            if plain:
                same_open += ok
            else:
                same_open_full += ok
            if not ok:
                check(f"{stem}: the original opens Java's file to the same content ({'stand-ins' if plain else 'unchanged'})", False)
    n = len(names)
    check(f"Java opens the original's project files to the same documents ({same_doc}/{n})", same_doc == n)
    check(f"project files saved by Java have the original's bytes but for the time of saving ({same_bytes}/{n})", same_bytes == n)
    check(f"the original (with the stand-ins) opens Java's project files to the same content ({same_open}/{n})", same_open == n)
    check(f"the unchanged original opens Java's project files to the same content ({same_open_full}/{n})", same_open_full == n)
    print("ALL THE SAME" if not failures else f"{len(failures)} DIFFERENCE(S)")
    return 1 if failures else 0


if __name__ == "__main__":
    command, folder = sys.argv[1], Path(sys.argv[2]).resolve()
    if command == "prepare":
        prepare(folder)
    else:
        sys.exit(verify(folder))
