"""Read-only cross-check of a finished benchmark. No dependencies on report.py or activity.py."""
import argparse
import csv
import json
import math
from pathlib import Path
import re
from statistics import mean

NS = 10**9
MS = 10**6


def require(ok, message):
    if not ok:
        raise ValueError(message)


def read(path):
    with path.open(encoding="utf-8-sig", newline="") as f:
        return list(csv.DictReader(f))


def decode(path):
    return json.loads(path.read_text(encoding="utf-8-sig"))


def diff(t):
    return [t[i] - t[i-1] for i in range(1, len(t))]


def stats(seq, label):
    """Use integer ranks, sums and sums of squares until converting nanoseconds to ms."""
    seq = sorted(seq)
    n = len(seq)
    require(n > 0 and seq[0] > 0, f"{label} has no usable positive durations")
    count = sum(t > 50*MS for t in seq)
    return {
        label+"_ms_mean": sum(seq)/(MS*n),
        label+"_ms_sd": math.sqrt(n*sum(x*x for x in seq) - sum(seq)**2)/(MS*n),
        label+"_ms_p95": seq[(95*n-1)//100]/MS,
        label+"_ms_p99": seq[(99*n-1)//100]/MS,
        label+"_ms_max": seq[-1]/MS,
        label+"_over50": count,
        label+"_over50_pct": 100*count/n,
    }


def segments(rows, frames, duration, test):
    """Split on inactive ticks. Use actual tick boundaries, including the post-tick idle gap."""
    groups = []
    for i, r in enumerate(rows):
        if not test(r):
            continue
        if not groups or groups[-1][-1] != i-1:
            groups.append([])
        groups[-1].append(i)
    results = []
    for indexes in groups:
        first, last = indexes[0], indexes[-1]
        lo = max(0, rows[first]["startNs"])
        hi = rows[last+1]["startNs"] if last+1 < len(rows) else duration
        present = [f for f in frames if lo <= f < hi]
        full = [rows[i] for i in indexes if rows[i]["startNs"] >= 0]
        results.append(dict(first_tick=rows[first]["tick"], last_tick=rows[last]["tick"],
                            includes_window_end=hi == duration, offset_s=lo/NS,
                            duration_s=(hi-lo)/NS, frames=len(present), fps=len(present)*NS/(hi-lo),
                            max_frame_ms=max(diff(present))/MS if len(present)>1 else None,
                            mspt=mean(r["endNs"]-r["startNs"] for r in full)/MS if full else None,
                            dynamics_ms=mean(r["rigidStepNs"] for r in full)/MS if full else None))
    return results


def counters(sensors, begin, end, pid):
    selected = [r for r in sensors if begin <= int(r["epoch_ns"]) < end and int(r["pid"]) == pid]
    require(selected, "no matching samples")
    gaps = diff([begin] + [int(r["epoch_ns"]) for r in selected] + [end])
    require(min(gaps) >= 0, "sensor time went backwards")
    out = {"samples": len(selected), "max_sample_gap_ms": max(gaps)/MS}
    for key in selected[0]:
        if key in ("epoch_ns", "epoch_ms", "dt_ms", "pid"):
            continue
        v = [float(r[key]) for r in selected if r[key] != ""]
        out[key+"_n"] = len(v)
        out[key+"_mean"] = sum(v)/len(v) if v else None
        out[key+"_peak"] = max(v) if v else None
    return out


def measure(root, sidecar, sensors, hw, log):
    meta = decode(sidecar)
    name = meta["scene"]
    require(sidecar.stem == "perf-"+name and meta["pid"] == hw["pid"], "scene/PID mismatch")
    require(meta["dropped"] == 0 and meta["interruptedLoops"] == 0, f"{name}: interruption")
    cfg = meta["startSettings"]
    require(cfg == meta["endSettings"], f"{name}: configuration changed")
    a, b = meta["begin"], meta["end"]
    duration = b["monoNs"]-a["monoNs"]
    offset = b["epochNs"]-a["epochNs"]-duration
    require(duration > 0 and abs(offset) < 50*MS, f"{name}: clock discrepancy")
    require(max(a["uncertaintyNs"], b["uncertaintyNs"]) < 20*MS, f"{name}: clock precision")
    commands = [(int(t), cmd) for t, cmd in re.findall(r"\[LW\w*QA\]\s+(\d+)\s+RUN ([^\r\n]+)", log)]
    require(any(cmd == "perf start "+name and abs(t*MS-a["epochNs"]) < 100*MS for t, cmd in commands),
            f"{name}: missing QA start")
    require(any(cmd == "perf stop" and abs(t*MS-b["epochNs"]) < 100*MS for t, cmd in commands),
            f"{name}: missing QA stop")
    require(not any(a["epochNs"] <= t*MS < b["epochNs"] and cmd.split()[0] in
                    {"frames","trace","shot","film","capture","video","record"} for t, cmd in commands),
            f"{name}: capture command in timed window")
    ev = read(sidecar.with_suffix(".csv"))
    activity = [{k:int(v) for k,v in r.items()} for r in read(root/f"activity-{name}.csv")]
    present = [int(r["start_ns"]) for r in ev if r["kind"] == "present"]
    loops = [int(r["start_ns"]) for r in ev if r["kind"] == "loop"]
    tick = [r for r in ev if r["kind"] == "tick"]
    tail = [int(r["start_ns"]) for r in ev if r["kind"] == "open_tick"]
    require(len(tail) == int(meta["openTick"]) and len(present) == len(loops) == meta["presents"] == meta["loops"],
            f"{name}: counts differ")
    require(len(tick) == len(activity) == meta["ticks"] and len(ev) == 2*len(present)+len(tick)+len(tail),
            f"{name}: incomplete activity")
    require(present[0] >= 0 and all(x <= y < z for x,y,z in zip(present,loops,present[1:]+[duration+1])),
            f"{name}: invalid present/loop chronology")
    require(all(x == 1 for x in diff([r["tick"] for r in activity])), f"{name}: tick ID gap")
    for i, (r, state) in enumerate(zip(tick, activity)):
        require((state["tick"], state["startNs"], state["endNs"]) ==
                tuple(int(r[k]) for k in ("tick", "start_ns", "end_ns")), f"{name}: misaligned server data")
        require(r["paused"] == "false" and int(r["budget_ns"]) == 50*MS, f"{name}: pause or non-20 TPS target")
        require(0 < state["endNs"] <= duration and state["startNs"] < state["endNs"], f"{name}: bad tick")
        if i:
            require(state["startNs"] >= activity[i-1]["endNs"], f"{name}: overlapping tick")
    intervals = diff(present)
    slow = sorted(intervals)[::-1][:1+(len(intervals)-1)//100]
    finished = [r for r in activity if r["startNs"] >= 0]
    costs = [r["endNs"]-r["startNs"] for r in finished]
    occupied = sum(r["endNs"]-max(0,r["startNs"]) for r in activity)
    unfinished = duration-max(0,tail[0]) if tail else 0
    metrics = dict(run=root.name, scene=name, pid=meta["pid"], start_epoch_ns=a["epochNs"],
                   end_epoch_ns=b["epochNs"], seconds=duration/NS, clock_drift_ms=offset/MS,
                   interrupted_loops=0, width=cfg["width"], height=cfg["height"],
                   profile=cfg["config"]["profile"], game_mode=cfg["gameMode"],
                   active_fps_limit=cfg["activeFpsLimit"], loops=len(loops), loops_per_s=len(loops)*NS/duration,
                   frames=len(present), frame_intervals=len(intervals), fps=len(present)*NS/duration,
                   low_1pct_n=len(slow), low_1pct_fps=NS*len(slow)/sum(slow),
                   first_gap_ms=present[0]/MS, final_gap_ms=(duration-present[-1])/MS,
                   ticks=len(finished), paused_ticks=0, tps=len(activity)*NS/duration, tick_sequence_gaps=0,
                   tick_budget_ms=50, tick_budget_pct=2*mean(costs)/MS,
                   ticks_over_budget_pct=100*sum(t > 50*MS for t in costs)/len(costs),
                   tick_busy_pct=100*(occupied+unfinished)/duration, tick_tail_lower_ms=unfinished/MS if tail else None,
                   **stats(intervals,"frame"), **stats(costs,"tick"),
                   **counters(sensors,a["epochNs"],b["epochNs"],meta["pid"]))
    def moving(r):
        return r["rigidObjects"] or r["newCells"]
    seconds = [sum(i*NS <= f < (i+1)*NS for f in present) for i in range(duration//NS)]
    details = dict(
        present_to_loop_max_ms=max(y-x for x,y in zip(present,loops))/MS,
        first_worst_frame_s=present[intervals.index(max(intervals))]/NS,
        counts_in_complete_seconds=seconds,
        over_budget=[dict(tick=r["tick"], time_s=r["startNs"]/NS, cost_ms=t/MS,
                          dynamics_ms=r["rigidStepNs"]/MS, moving_cells=r["rigidObjects"])
                     for t,r in zip(costs,finished) if t > 50*MS],
        created=sum(r["newCells"] for r in activity), peak_moving_cells=max(r["rigidObjects"] for r in activity),
        peak_wet=max(r["wetColumns"] for r in activity), wet_ticks=sum(r["wetColumns"]>0 for r in activity),
        motion=segments(activity,present,duration,moving),
        simultaneous=segments(activity,present,duration,lambda r: moving(r) and r["wetColumns"]>0),
    )
    return metrics, details


def compare(measured, saved, fmt):
    require(set(measured) == set(saved)-{"warnings"}, f"{fmt}: field list differs")
    for k, expected in measured.items():
        v = saved[k]
        if expected is None:
            matches = v in (None, "")
        elif isinstance(expected, str):
            matches = v == expected
        elif isinstance(expected, int) and k.endswith("epoch_ns"):
            matches = int(v) == expected
        else:
            matches = math.isclose(float(v), expected, abs_tol=1e-8, rel_tol=1e-11)
        require(matches, f"{fmt} {measured['scene']}.{k}: saved {v} / recomputed {expected}")


def main(root):
    require((root/"exit.txt").read_text().strip() == "0", "client exit status is not zero")
    sensors = read(root/"sensors.csv")
    hw = decode(root/"hardware.json")
    log = (root/"client.log").read_text(encoding="utf-8", errors="replace")
    require(all(r["pid"] == str(hw["pid"]) for r in sensors), "mixed PID sensor recording")
    require(all(x > 0 for x in diff([int(r["epoch_ns"]) for r in sensors])), "sensor time order")
    results = [measure(root, f, sensors, hw, log) for f in root.glob("perf-*.json") if f.stem != "perf-summary"]
    results.sort(key=lambda item: item[0]["start_epoch_ns"])
    require(results and all(x[0]["end_epoch_ns"] <= y[0]["start_epoch_ns"]
                            for x,y in zip(results,results[1:])), "no scene or overlapping scenes")
    # Open derived values only after recomputing all scenes.
    summary_csv = read(root/"perf-summary.csv")
    summary_json = [s["metrics"] for run in decode(root/"perf-summary.json") for s in run["windows"]]
    for fmt, rows in (("CSV",summary_csv), ("JSON",summary_json)):
        require(len(rows) == len(results), f"{fmt}: summary count differs")
        for values, _ in results:
            saved = [r for r in rows if r["scene"] == values["scene"]]
            require(len(saved) == 1, f"{fmt}: missing or duplicate scene")
            compare(values, saved[0], fmt)
    for r, details in results:
        print(f"{r['scene']}: {len(r)} fields agree in CSV and JSON. "
              f"{r['frames']} presents, {r['fps']:.3f} FPS, {r['low_1pct_fps']:.3f} slow 1%, "
              f"{r['ticks']} ticks, {r['samples']} resource samples.")
        print(json.dumps(details, ensure_ascii=False))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("directory", type=Path)
    main(parser.parse_args().directory)
