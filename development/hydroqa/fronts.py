"""Inspect the observed flood front up to the first QA player death, if any."""
from pathlib import Path
from collections import Counter, defaultdict
import argparse
import json
import math
from analyse import rows, flag


def point(r):
    if not r:
        return None
    out = {k:r[k] for k in ("tick", "onGround", "floodFeet", "floodEyes", "inWater", "eyeWater", "realBox",
                             "passenger", "air", "health", "lastDamage", "alive")}
    for k in ("x","y","z","eyeY","surface","bed","depth","flowX","flowZ","dy","feetGroundGap"):
        value = float(r[k])
        out[k] = round(value,6) if math.isfinite(value) else None
    return out


def inspect(data, first, end, last_event):
    stats = Counter()
    hits, near, frozen = [], [], []
    contact = None
    for t, r in data.items():
        p = data.get(t-1)
        if t > last_event+1 and flag(r,"inWater") and not flag(r,"realBox") and not flag(r,"floodFeet"):
            frozen.append(r)
        if not p or t < first or t > end:
            continue
        if not contact and flag(r,"floodFeet"):
            dry = [data[s] for s in range(t-20,t) if s in data]
            contact = dict(before=point(p), at=point(r), after=point(data.get(t+1)),
                           dry20=sum(not flag(q,"floodFeet") and not flag(q,"realBox") for q in dry),
                           ground20=sum(flag(q,"onGround") for q in dry),
                           yRange20=[min(float(q["y"]) for q in dry), max(float(q["y"]) for q in dry)])
        if float(p["health"]) > float(r["health"]):
            hits.append({"tick":t, "hp":r["health"], "cause":r["lastDamage"]})
        if not all(flag(q,"alive") and not flag(q,"passenger") and not flag(q,"realBox") for q in [r,p]):
            continue
        if "entityTick" in r and (int(r["entityTick"]) != int(p["entityTick"])+1 or
                                  not flag(p,"entityTicking") or not flag(r,"entityTicking")):
            stats["pausedOrDiscontinuous"] += 1
            continue
        if flag(p,"floodFeet") and flag(r,"floodFeet"):
            stats["wetPairs"] += 1
            if not flag(r,"inWater"): stats["unexpectedDry"] += 1
            if not flag(r,"onGround") and float(r["y"]) > float(p["y"]): stats["wetRising"] += 1
        if flag(p,"floodEyes") and flag(r,"floodEyes"):
            stats["eyesPairs"] += 1
            if int(r["air"]) < int(p["air"]): stats["airLoss"] += 1
        if not flag(p,"floodFeet") and not flag(r,"floodFeet"):
            stats["dryPairs"] += 1
            if flag(r,"inWater"): stats["unexpectedWet"] += 1
            if not any(flag(q,"jumping") or flag(q,"floodBox") for q in [p,r]) and not flag(r,"onGround") and \
                    float(r["feetGroundGap"]) > .25 and abs(float(r["dy"])) < .025:
                stats["dryNearZeroVelocity"] += 1
                if abs(float(p["y"]) - float(r["y"])) < .0001: stats["dryStationary"] += 1
                near.append([t, float(p["y"]), float(r["y"]), float(r["dy"])])
    after_event = None
    if frozen:
        keys = ("x","y","z","dx","dy","dz","inWater","health","air")
        after_event = dict(first=int(frozen[0]["tick"]), last=int(frozen[-1]["tick"]), rows=len(frozen),
                           distinctPoseVelocityHealthAir=len({tuple(r[k] for k in keys) for r in frozen}))
    return dict(species=next(iter(data.values()))["species"], firstContact=contact, counted=stats,
                nearZeroCandidates=near, postEventWetFlags=after_event, hits=hits)


def main(folder, marks):
    series = defaultdict(dict)
    frames = [r for r in rows(folder/"frames.csv") if int(r["eventId"]) >= 0]
    if not frames: raise ValueError("No captured weather event")
    if len({r["eventId"] for r in frames}) != 1: raise ValueError("Use one storm per capture")
    begin, last = int(frames[0]["tick"]), int(frames[-1]["tick"])
    deaths = []
    for row in rows(folder/"entities.csv"):
        if row["species"] not in {"player","cow","sheep","villager","chicken"}: continue
        tick = int(row["tick"])
        series[row["id"]][tick] = row
        if row["species"] == "player" and not flag(row,"alive") and begin <= tick <= last:
            deaths.append(tick)
    death = min(deaths) if deaths else None
    end = death or last
    individuals = {k:inspect(v,begin,end,last) for k,v in series.items()}
    totals = defaultdict(Counter)
    for v in individuals.values():
        totals[v["species"]].update(v["counted"])
        if v["species"] in {"sheep","cow"}: totals["cattleAndSheep"].update(v["counted"])
    selected = {str(t):{i:point(d[t]) for i,d in series.items() if t in d} for t in marks}
    evidence = dict(eventBegin=begin, playerDeath=death, pairHorizon=end, lastEvent=last, lastWater=frames[-1],
                    totals=dict(totals), individuals=individuals, selected=selected)
    target = Path(__file__).resolve().parent / "reports"
    target.mkdir(exist_ok=True)
    dest = target / (folder.parent.name + "-" + folder.name + "-fronts.json")
    dest.write_text(json.dumps(evidence,indent=2,allow_nan=False)+"\n",encoding="utf-8")
    print(dest)
    print(json.dumps(dict(totals),indent=2))


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("capture",type=Path)
    args.add_argument("marks",type=int,nargs="*")
    x = args.parse_args()
    main(x.capture,x.marks)
