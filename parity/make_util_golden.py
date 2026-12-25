"""Reference values for the number, text and random helpers (run with the original app's Python)."""
import json, random, sys
from pathlib import Path

out = Path(sys.argv[1])
rng = random.Random(12345)
floats = [0.1, 1.0, -0.0, 2.5, 0.125, 1e16, 1.5e-05, 123456789.123, 1e-4, 9.999999e15, 1/3, 2/3, 1e22, 5e-324,
          1.005, 2.675, 0.5, 1.5, -2.5, 100.0, 1234567.891, 0.045, 28316.846592, 121.92, 35.3146667]
floats += [rng.uniform(-1e6, 1e6) for _ in range(200)] + [rng.random() * 10 ** rng.randint(-8, 18) for _ in range(200)]
doc = {"a": 1, "b": 1.0, "c": [1, 2.5, None, True, "x\u00e9\u4e2d\"\\\n"], "z": {"k": -0.0, "big": 12345678901234567890, "e": 1e-7}}
data = {
    "floats": [[x.hex(), repr(x), round(x, 2), round(x, 4), f"{x:.2f}", f"{x:,.1f}", f"{x:g}", round(x) if abs(x) < 1e15 else None]
               for x in floats],
    "json": [json.dumps(doc), json.dumps(doc, indent=1), json.dumps(doc, separators=(",", ":")), json.dumps(doc, sort_keys=True)],
    "random": {},
}
for seed in (0, 1, 3, 2026, 2**40 + 7, -5):
    r = random.Random(seed)
    first = [r.random() for _ in range(5)]
    order = list(range(57)); r.shuffle(order)
    small = list(range(7)); r.shuffle(small)
    data["random"][str(seed)] = {"random": [x.hex() for x in first], "shuffle57": order, "shuffle7": small,
                                 "randint": [r.randint(3, 900) for _ in range(20)]}
out.write_text(json.dumps(data, indent=1), encoding="utf-8")
print("written", out)
