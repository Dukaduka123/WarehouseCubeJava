"""Consolidation with the clock taken out, for loads on which the "whole pallets moved" search runs
into its 20 second deadline (80 pallets and more): how far that search gets then depends on the
speed of the computer, so the two programs can only be compared with the deadline out of the way.

    record <manifest> <requests.json> <reference.json>   import the manifest with the reference
                                                         application, write one consolidation
                                                         request per strategy and what it answers
    compare <reference.json> <other.json>                the differences, in the manner of
                                                         compare_backends.py

Between the two, ``com.warehousecube.core.ConsolidationUnhurried <requests.json> <other.json>``
(test classes) answers the same requests. Both sides hold the clock that the consolidation reads at
zero and give every arrangement search a thousand times its time, exactly as the reference tests of
the consolidation do. Run with the reference application's interpreter and its ``src`` on the path.
"""

from __future__ import annotations

import base64
import copy
import json
import sys
import types
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

STRATEGIES = ("stack_pallets", "balanced", "min_pallets", "max_utilization", "min_handling", "best_trailer_fit")


def record(manifest: Path, requests_out: Path, reference_out: Path) -> None:
    from wcapp import jobs
    from wcapp import palletize as Z
    from wcapp.api import Api
    from compare_backends import new_project

    api = Api(desktop=False, output_dir=None)
    call = lambda m, **p: json.loads(api.call(m, json.dumps(p)))  # noqa: E731
    boot = call("bootstrap")
    project = new_project(boot, manifest.stem)
    opened = call("import_open", filename=manifest.name, data_b64=base64.b64encode(manifest.read_bytes()).decode())
    done = call("import_commit", token=opened["token"], skip_invalid=True)
    wh = {k: v for k, v in project.items() if k not in ("plans", "remaining")}
    answer = call("wh_import", project=wh, lines=done["lines"], pallets=done.get("pallets") or [], mode="replace")
    assert answer["ok"], answer
    wh.update(answer["project"])
    api.shutdown()
    requests = [{"kind": "consolidate", "project": wh, "request": {"all": True, "strategy": s}} for s in STRATEGIES]
    requests_out.write_text(json.dumps(requests), encoding="utf-8")

    Z.time = types.SimpleNamespace(perf_counter=lambda: 0.0)
    real_build = Z.build

    def build(p, items, *, mixed, options=None, time_limit=2.0):
        return real_build(p, items, mixed=mixed, options=options, time_limit=time_limit * 1000)

    Z.build = build
    results = []
    for request in requests:
        try:
            job = jobs.prepare(copy.deepcopy(request))
            results.append({"result": jobs.run(job, lambda kind, payload: None)})
        except Exception as e:
            results.append({"refused": str(e), "type": type(e).__name__})
        print(request["request"]["strategy"], (results[-1].get("result") or {}).get("message") or results[-1].get("refused"), flush=True)
    reference_out.write_text(json.dumps(results), encoding="utf-8")


def compare(reference: Path, other: Path) -> int:
    from compare_backends import Side, diff

    a, b = json.loads(reference.read_text(encoding="utf-8")), json.loads(other.read_text(encoding="utf-8"))
    different = 0
    for strategy, ra, rb in zip(STRATEGIES, a, b):
        sa, sb = Side("a", ""), Side("b", "")
        found = diff(sa.neutral(ra), sb.neutral(rb))
        different += bool(found)
        print(f"{strategy}: {'identical' if not found else 'DIFFERENT'}")
        for d in found[:6]:
            print(f"    {d['at']}\n      a: {str(d['a'])[:200]}\n      b: {str(d['b'])[:200]}")
    return different


if __name__ == "__main__":
    if sys.argv[1] == "record":
        record(Path(sys.argv[2]), Path(sys.argv[3]), Path(sys.argv[4]))
    else:
        sys.exit(1 if compare(Path(sys.argv[2]), Path(sys.argv[3])) else 0)
