#!/usr/bin/env python3
"""Totals of the Wi-Fi and Bluetooth trial (RadioProbe), read over USB from the g55's debug build.

Nothing is saved on the PC. Names only with --names: do not paste that output anywhere.
"""
import json
import subprocess
import sys
from collections import Counter, defaultdict
from datetime import datetime

got = subprocess.run(
    ["adb", "exec-out", "run-as uk.co.ekult.ping sh -c 'cat files/radio/*.jsonl'"],
    capture_output=True, text=True, errors="replace",
)
lines = []
for text in got.stdout.splitlines():
    try:
        lines.append(json.loads(text))
    except ValueError:
        pass
if not lines:
    sys.exit("Nothing recorded yet, or the phone is not connected.")
samples = sorted((x for x in lines if "battery" in x), key=lambda x: x["t"])
links = [x for x in lines if "link" in x]
scans = [x for x in samples if "wifi" in x]
when = lambda t: datetime.fromtimestamp(t).strftime("%d %b %H:%M")

print(f"{when(samples[0]['t'])} to {when(samples[-1]['t'])}: {len(samples)} samples, {len(scans)} with scans, "
      f"{len(links)} connections or disconnections, {len(got.stdout) / 1e6:.1f} MB")
print("Errors:", dict(Counter(f"{k} {x[k].get('error') or x[k].get('failed')}" for x in scans for k in ("wifi", "ble")
                             if x[k].get("error") or x[k].get("failed"))) or "none")
for screen in (True, False):
    some = [x for x in scans if x["battery"]["screen"] == screen]
    if some:
        mean = lambda f: sum(map(f, some)) / len(some)
        print(f"Screen {'on ' if screen else 'off'}: {len(some)} scans, on average "
              f"{mean(lambda x: len(x['wifi'].get('aps', []))):.1f} access points and "
              f"{mean(lambda x: len({a['address'] for a in x['ble'].get('adverts', [])})):.1f} Bluetooth devices; "
              f"Wi-Fi list new in {sum(x['wifi'].get('updated') is True for x in some)}")

known, new = set(), defaultdict(int)
for x in scans:
    here = {a["bssid"] for a in x["wifi"].get("aps", [])}
    new[when(x["t"])[:6]] += len(here - known)
    known |= here
print("Access points never seen before, per day:", dict(new))
kinds = defaultdict(set)
for x in scans:
    for a in x["ble"].get("adverts", []):
        kinds[a["kind"]].add(a["address"])
print("Bluetooth addresses by kind:", {k: len(v) for k, v in kinds.items()})

# Between samples in a row, unplugged and with the screen off at both ends.
used, hours = Counter(), Counter()
for a, b in zip(samples, samples[1:]):
    ends = (a["battery"], b["battery"])
    gap = (ends[1]["at"] - ends[0]["at"]) / 3.6e6
    if gap < 0.2 and not any(e["plugged"] or e["screen"] for e in ends) and datetime.fromtimestamp(a["t"]).hour < 7:
        key = "wifi" in a
        used[key] += (ends[0]["uAh"] - ends[1]["uAh"]) / 1000
        hours[key] += gap
for key, name in ((True, "with scans"), (False, "without")):
    if hours[key]:
        print(f"Night, unplugged, screen off, {name}: {used[key] / hours[key]:.1f} mAh per hour ({hours[key]:.1f} h)")
if not hours:
    print("Battery: no unplugged night hours yet")

if "--names" in sys.argv:
    for title, names in (
        ("Networks", Counter(n for x in scans for n in {a.get("ssid") for a in x["wifi"].get("aps", [])} if n)),
        ("Bluetooth", Counter(n for x in scans for n in {a.get("name") for a in x["ble"].get("adverts", [])} if n)),
        ("Connected", Counter(x.get("name") for x in links if x["link"] == "on")),
    ):
        print(f"\n{title} (scans seen in)")
        for name, count in names.most_common():
            print(f"{count:6} {name}")
