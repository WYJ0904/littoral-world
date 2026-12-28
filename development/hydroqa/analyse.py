"""Summarise sealed, real HydroChecks observations without touching the save or the client."""
from __future__ import annotations
from collections import Counter, defaultdict, deque
from pathlib import Path
import argparse
import csv
import json
import math
import re
import statistics


def rows(path: Path):
    with path.open(encoding="utf-8-sig", newline="") as stream:
        for i, row in enumerate(csv.DictReader(stream), 2):
            if None in row or None in row.values():
                raise ValueError(f"{path.name} malformed row {i}")
            yield row


def flag(row, name):
    if row[name] not in ("true", "false"):
        raise ValueError(f"{name} should be a boolean, got {row[name]}")
    return row[name] == "true"


def bounds(values):
    a = list(values)
    return None if not a else [min(a), max(a)]


def frame_stats(frames):
    ticks = [int(r["tick"]) for r in frames]
    active = [r for r in frames if int(r["eventId"]) >= 0]
    wet = [r for r in active if int(r["wetColumns"])]
    max_residual = max((abs(float(r["residual"])) for r in active), default=None)
    gaps = [(a, b) for a, b in zip(ticks, ticks[1:]) if b != a + 1]
    invalid = [int(r["tick"]) for r in active if int(r["age"]) != int(r["frameAge"])]
    missed = [int(q["tick"]) for p, q in zip(active, active[1:]) if p["eventId"] == q["eventId"]
              and int(q["revision"]) != int(p["revision"]) + 1]
    phases = Counter("idle" if int(r["eventId"]) < 0 else "drain" if flag(r, "draining")
                     else "warning" if flag(r, "warning") else "active" for r in frames)
    return dict(tickRange=bounds(ticks), capturedTicks=len(ticks), gaps=gaps,
                frameAgeMismatchTicks=invalid, revisionGapTicks=missed, phases=phases,
                eventIDs=sorted({int(r["eventId"]) for r in active}),
                sourceTypes=sorted({r["sourceType"] for r in active}),
                damageModes=sorted({int(r["disaster"]) for r in active}),
                wetTicks=len(wet), wetTickRange=bounds(int(r["tick"]) for r in wet),
                peakWetColumns=max((int(r["wetColumns"]) for r in active), default=None),
                peakVolume=max((float(r["volume"]) for r in active), default=None),
                peakDepth=max((float(r["maxDepth"]) for r in active), default=None),
                maxAbsResidual=max_residual,
                lastEventFrame=active[-1] if active else None,
                reachesIdleAfterEvent=bool(active and int(frames[-1]["eventId"]) < 0))


def gauge_stats(path):
    stages = defaultdict(lambda: defaultdict(list))
    first_wet = {}
    for row in rows(path):
        probe, stage = row["probe"], row["stage"]
        if flag(row, "wet"):
            first_wet.setdefault(probe, int(row["tick"]))
        if probe in {"up", "gap", "down", "tail", "far", "left", "right", "leftReturn", "rightReturn"}:
            stages[stage][probe].append(row)
    result = {}
    for stage, probes in stages.items():
        info = result[stage] = {}
        for name, samples in probes.items():
            wet = [r for r in samples if flag(r, "wet")]
            avg = lambda rr, field: statistics.fmean(float(r[field]) for r in rr)
            world = [r for r in samples if math.isfinite(float(r["worldTop"]))]
            bed = [r for r in samples if math.isfinite(float(r["bed"]))]
            aligned = [r for r in bed if abs(float(r["worldTop"]) - float(r["bed"])) < .001]
            info[name] = dict(x=int(samples[0]["x"]), z=int(samples[0]["z"]),
                              ticks=bounds(int(r["tick"]) for r in samples), totalTicks=len(samples),
                              wetTicks=len(wet), wetRange=bounds(int(r["tick"]) for r in wet),
                              worldTopRange=bounds(float(r["worldTop"]) for r in world),
                              bedRange=bounds(float(r["bed"]) for r in bed),
                              firstTopMatchesBed=int(aligned[0]["tick"]) if aligned else None,
                              peakDepth=max(float(r["depth"]) for r in samples),
                              depthFirst20=avg(samples[:20], "depth"),
                              depthLast20=avg(samples[-20:], "depth"),
                              normalFlowFirst20=avg(samples[:20], "normalFlow"),
                              normalFlowLast20=avg(samples[-20:], "normalFlow"),
                              peakAbsNormalFlow=max(abs(float(r["normalFlow"])) for r in samples))
    return {"firstWetByProbe": first_wet, "barrierStages": result}


def animal_stats(path):
    """Use contiguous samples only. Entity fluid flags can lag the end-of-tick field by one sample."""
    roster = {r["id"]: r for r in rows(path / "subjects.csv")}
    outcomes = {r["id"]: r for r in rows(path / "outcomes.csv")}
    if roster.keys() != outcomes.keys():
        raise ValueError("unmatched roster and final outcome IDs")
    prior = {}
    preceding = defaultdict(lambda: deque(maxlen=19))
    series = defaultdict(Counter)
    first_contact = {}
    exceptions = defaultdict(list)
    for r in rows(path / "entities.csv"):
        subject, tick = r["id"], int(r["tick"])
        stats = series[subject]
        stats["rows"] += 1
        p = prior.get(subject)
        prior[subject] = r
        if not p or int(p["tick"]) + 1 != tick:
            preceding[subject].clear()
            continue
        if "entityTick" in r and (not flag(r,"entityTicking") or not flag(p,"entityTicking") or
                                  int(r["entityTick"]) != int(p["entityTick"]) + 1):
            stats["pausedOrDiscontinuous"] += 1
            preceding[subject].clear()
            continue
        if not (flag(p, "alive") and flag(r, "alive")):
            if flag(p, "alive") and not flag(r, "alive"):
                stats["lastDamageAtDeath"] = r["lastDamage"]
                stats["deathTick"] = tick
            continue
        if flag(r, "passenger") or flag(p, "passenger"):
            stats["pairedPassengerTicks"] += 1
            preceding[subject].clear()
            continue
        if flag(r,"realBox") or flag(p,"realBox"):
            stats["pairedWithNativeWater"] += 1
            preceding[subject].clear()
            continue
        before, now = flag(p, "floodFeet"), flag(r, "floodFeet")
        if now and not before and subject not in first_contact:
            window = list(preceding[subject]) + [p]
            first_contact[subject] = dict(tick=tick, y=float(r["y"]), depthAtFeet=float(r["surface"])-float(r["y"]),
                                          dryPreviousTicks=len(window), dryY=bounds(float(m["y"]) for m in window),
                                          dryYVel=bounds(float(m["dy"]) for m in window),
                                          dryJumpTicks=sum(flag(m, "jumping") for m in window),
                                          dryGroundTicks=sum(flag(m, "onGround") for m in window))
        if not before and not now:
            preceding[subject].append(p)
            stats["consecutiveDryTicks"] += 1
            if flag(r,"inWater"):
                stats["unexpectedWetFlag"] += 1
                if len(exceptions[subject]) < 10:
                    exceptions[subject].append([tick,"unexpectedWetFlag"])
            if not flag(p, "floodBox") and not flag(r, "floodBox") and not flag(r, "jumping") and not flag(p, "jumping"):
                if float(r["feetGroundGap"]) > .25 and abs(float(r["dy"])) < .025 and not flag(r, "onGround"):
                    stats["dryHoverCandidateTicks"] += 1
                    if len(exceptions[subject]) < 10:
                        exceptions[subject].append([tick,"dryHoverCandidate"])
        else:
            preceding[subject].clear()
        if before and now:
            stats["consecutiveFloodTicks"] += 1
            if not flag(r,"inWater"):
                stats["unexpectedDryFlag"] += 1
                if len(exceptions[subject]) < 10:
                    exceptions[subject].append([tick,"unexpectedDryFlag"])
            if float(r["y"]) > float(p["y"]) and not flag(r,"onGround"):
                stats["wetRisingTicks"] += 1
            if math.hypot(float(p["flowX"]), float(p["flowZ"])) > .015:
                stats["flowSamples"] += 1
                if float(r["dx"])*float(p["flowX"]) + float(r["dz"])*float(p["flowZ"]) > 0:
                    stats["positiveVelocityProjection"] += 1
        if flag(p, "floodEyes") and flag(r, "floodEyes"):
            stats["consecutiveFloodEyeTicks"] += 1
            if not flag(r,"eyeWater"):
                stats["unexpectedDryEyeFlag"] += 1
            if int(r["air"]) < int(p["air"]):
                stats["airLossTicks"] += 1
        if not flag(p,"floodEyes") and not flag(r,"floodEyes") and int(r["air"]) > int(p["air"]):
            stats["airRestorationTicks"] += 1
    focus = {}
    groups = defaultdict(Counter)
    for key, out in outcomes.items():
        stats = series[key]
        if int(out["samples"]) != stats["rows"]:
            raise ValueError(f"sample count mismatch for {key}")
        natural = not flag(out,"test")
        group = ("ambient-" if natural else "stock-") + out["species"]
        g = groups[group]
        g["subjects"] += 1
        g[out["status"]] += 1
        g["wetSubjects"] += int(int(out["wetTicks"]) > 0)
        for field in ("wetTicks", "floodEyeTicks", "drownHits"):
            g[field] += int(out[field])
        for field, count in stats.items():
            if field not in {"deathTick","lastDamageAtDeath"}:
                g[field] += count
        if out["species"] in {"sheep","cow","villager","player"} or int(out["drownHits"]):
            focus[key] = dict(out, origin=roster[key]["origin"], contact=first_contact.get(key),
                              observed=stats, examples=exceptions[key])
    return {"species": dict(groups), "individuals": focus}


def land_stats(path):
    before_empty = {"air","cave_air","void_air","water"}
    terrain = {"SHORE","EARTH","ROADBED","UNDERFOOT","ROAD","SANDSTONE","FIELD"}
    changed, removed, cuts, containers = Counter(), Counter(), Counter(), Counter()
    for r in rows(path / "final.csv"):
        group, before, after = r["group"], r["initial"], r["final"]
        if group == "CONTAINER":
            containers["intact" if before == after else "changed"] += 1
        if before == after:
            continue
        changed[group] += 1
        if before not in before_empty and after in before_empty:
            removed[group] += 1
            if group in terrain:
                cuts[r["x"], r["z"]] += 1
    changes = Counter(r["stage"] for r in rows(path / "changes.csv"))
    checks = {}
    for file in sorted(path.glob("recheck-*.csv")):
        result = checks[file.name] = Counter()
        for r in rows(file):
            if r["recheck"] == "unloaded":
                result["unloaded"] += 1
            elif r["initial"] != r["final"]:
                result["persisted" if r["final"] == r["recheck"] else
                       "reverted" if r["initial"] == r["recheck"] else "changedAgain"] += 1
            else:
                result["unchanged" if r["initial"] == r["recheck"] else "changedLater"] += 1
    return dict(blockTransitions=changes, netChanged=changed, removedSolid=removed, containers=containers,
                multiLayerColumns=sum(v > 1 for v in cuts.values()), deepestCut=max(cuts.values(), default=0),
                reopened=checks)


def analyse(path: Path):
    events = list(rows(path / "events.csv"))
    if not events or not events[-1]["event"].startswith("STOP "):
        raise ValueError(f"{path}: missing hydro stop, no sealed result")
    counters = Counter()
    for row in events:
        for name, n in re.findall(r"\b((?:flood|refuge)[A-Z][A-Za-z]+)=(\d+)", row["event"]):
            counters[name] = max(counters[name], int(n))
    coverage = {k:int(n) for k,n in re.findall(r"\b(unavailableColumns|unavailablePoints)=(\d+)",events[-1]["event"])}
    return dict(label=path.name, events=[row for row in events if not row["event"].startswith("PULSE ")],
                finalCoverage=coverage, diagnosticPeaks=counters, frames=frame_stats(list(rows(path / "frames.csv"))),
                gauges=gauge_stats(path / "gauges.csv"), animals=animal_stats(path), land=land_stats(path))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("capture", type=Path, nargs="+")
    parser.add_argument("--write", action="store_true", help="save under development/hydroqa/reports")
    args = parser.parse_args()
    output = Path(__file__).resolve().parent / "reports"
    for folder in args.capture:
        report = analyse(folder)
        data = json.dumps(report, ensure_ascii=False, indent=2, allow_nan=False)
        if args.write:
            output.mkdir(exist_ok=True)
            dest = output / (folder.parent.name + "-" + folder.name + ".json")
            dest.write_text(data + "\n", encoding="utf-8")
            print(dest)
        else:
            print(data)
