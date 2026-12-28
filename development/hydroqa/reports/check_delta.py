"""Re-read only StreamD/delta telemetry. Derived evidence stays beside this file."""
from pathlib import Path
import csv
import json
import math
import re
import statistics
from collections import Counter, defaultdict


OUT = Path(__file__).resolve().parent
BASE = OUT.parents[2] / "lab/StreamD/observations/delta"
BREACH, HELM = BASE/"hydro-breach", BASE/"hydro-helm"
LOG = (BASE / "client.log").read_text(encoding="utf-8", errors="replace").splitlines()


def read(path):
    with path.open(encoding="utf-8-sig",newline="") as handle:
        for row in csv.DictReader(handle):
            if None in row or None in row.values(): raise ValueError(f"incomplete row in {path.name}")
            yield row


def table(name, records):
    with (OUT/name).open("w",encoding="utf-8",newline="") as handle:
        writer = csv.DictWriter(handle,fieldnames=list(records[0]))
        writer.writeheader()
        writer.writerows(records)


def yes(row, key):
    if row[key] not in ("true","false"): raise ValueError(key)
    return row[key] == "true"


def xyz(row):
    return tuple(float(row[dim]) for dim in "xyz")


def horizontal(a,b):
    return math.hypot(float(a["x"])-float(b["x"]),float(a["z"])-float(b["z"]))


def ranges(ticks):
    groups = []
    for t in ticks:
        if not groups or t != groups[-1][-1]+1: groups.append([])
        groups[-1].append(t)
    return [[g[0],g[-1],len(g)] for g in groups]


def frames(folder):
    f = list(read(folder/"frames.csv"))
    storm = [r for r in f if int(r["eventId"]) >= 0]
    drain = [r for r in storm if yes(r,"draining")]
    wet = [r for r in storm if int(r["wetColumns"])]
    changes = Counter(f'{r["initial"]}->{r["final"]}' for r in read(folder/"final.csv"))
    events = list(read(folder/"events.csv"))
    assert events[-1]["event"].startswith("STOP ")
    return dict(captured=len(f),eventTicks=[int(storm[0]["tick"]),int(storm[-1]["tick"])],
                tickSkips=sum(int(b["tick"])!=int(a["tick"])+1 for a,b in zip(f,f[1:])),
                revisionSkips=sum(int(b["revision"])!=int(a["revision"])+1 for a,b in zip(storm,storm[1:])),
                ageMismatches=sum(r["age"]!=r["frameAge"] for r in storm),
                damageModes=sorted({int(r["disaster"]) for r in f}),
                wetRange=ranges(int(r["tick"]) for r in wet),
                peakWet=max(int(r["wetColumns"]) for r in storm),peakDepth=max(float(r["maxDepth"]) for r in storm),
                peakVolume=max(float(r["volume"]) for r in storm),
                maxAbsResidual=max(abs(float(r["residual"])) for r in storm),
                drainTicks=[int(drain[0]["tick"]),int(drain[-1]["tick"]),len(drain)],
                volumeIncreases=sum(float(b["volume"])>float(a["volume"]) for a,b in zip(drain,drain[1:])),
                footprintIncreases=sum(int(b["wetColumns"])>int(a["wetColumns"]) for a,b in zip(drain,drain[1:])),
                lastEventVolume=float(storm[-1]["volume"]),lastEventWet=int(storm[-1]["wetColumns"]),
                firstIdleAfter=int(next(r["tick"] for r in f if int(r["tick"])>int(storm[-1]["tick"]))),
                finalTypes=changes,
                coverage=dict(re.findall(r"(unavailableColumns|unavailablePoints)=(\d+)",events[-1]["event"])))


def barrier():
    readings = defaultdict(dict)
    for r in read(BREACH/"gauges.csv"):
        readings[r["probe"]][int(r["tick"])] = r
    history = []
    for r in read(BREACH/"events.csv"):
        if not r["event"].startswith("INTERACTION "): continue
        t = int(r["gameTick"])
        before,after = readings["gap"][t],readings["gap"][t+1]
        history.append(dict(tick=t,receipt=r["event"],beforeTop=float(before["worldTop"]),
                            beforeBed=float(before["bed"]),beforeDepth=float(before["depth"]),
                            nextTop=float(after["worldTop"]),nextBed=float(after["bed"]),
                            nextDepth=float(after["depth"]),nextFlow=float(after["normalFlow"])))
    names = ["up","gap","down","tail","left","right","leftReturn","rightReturn","leftCrest","rightCrest"]
    sample = []
    for t in sorted(readings["gap"]):
        record = {"tick":t, "stage":readings["gap"][t]["stage"]}
        for name in names:
            r = readings[name][t]
            for key in ("worldTop","bed","depth","normalFlow"):
                record[name+"_"+key]=r[key]
        sample.append(record)
    table("delta-wall.csv", sample)
    return dict(interactions=history,wetRanges={name:ranges(t for t,r in readings[name].items() if yes(r,"wet"))
                                               for name in names})


def boat():
    server = list(read(BASE/"boat-server.csv"))
    client = list(read(BASE/"boat-client.csv"))
    assert {q["id"] for q in server+client} == {"699"}
    s = {int(r["gameTime"]):r for r in server}
    c = [r for r in client if yes(r,"flood") and yes(r,"authoritative")]
    replica = [r for r in server if yes(r,"flood") and not yes(r,"authoritative")]
    pairs = []
    for a,b in zip(c,replica,strict=True):
        pairs.append(dict(clientTick=a["gameTime"],serverTick=b["gameTime"],
                          tickOffset=int(b["gameTime"])-int(a["gameTime"]),
                          clientX=a["x"],clientY=a["y"],clientZ=a["z"],
                          serverX=b["x"],serverY=b["y"],serverZ=b["z"],
                          distance=math.dist(xyz(a),xyz(b)),clientYaw=a["yaw"],serverYaw=b["yaw"],
                          yawError=abs(float(a["yaw"])-float(b["yaw"])),
                          paddling=a["paddling"],serverPaddling=b["paddling"],
                          draft=float(a["surface"])-float(a["y"]),pitch=a["pitch"],roll=a["roll"],rudder=a["rudder"]))
    table("delta-boat-pairs.csv",pairs)
    def segment(a,b):
        return dict(ticks=[a,b],net=horizontal(s[a],s[b]),
                    path=sum(horizontal(s[t],s[t-1])for t in range(a+1,b+1)),
                    yaw=[float(s[a]["yaw"]),float(s[b]["yaw"])])
    return dict(serverRows=len(server),clientRows=len(client),paired=len(pairs),
                timeSteps=Counter(int(b["gameTime"])-int(a["gameTime"]) for a,b in zip(client,client[1:])),
                clockOffsets=Counter(q["tickOffset"] for q in pairs),
                exactXYZ=sum(q["distance"]==0 for q in pairs),exactYaw=sum(q["yawError"]==0 for q in pairs),
                disagreeTicks=[int(q["clientTick"]) for q in pairs if q["distance"]!=0],
                maxError=max(q["distance"] for q in pairs),medianDraft=statistics.median(q["draft"] for q in pairs),
                hullRanges={k:[min(float(q[k]) for q in pairs),max(float(q[k]) for q in pairs)]
                            for k in ["draft","pitch","roll","rudder"]},
                clientPaddle=sum(yes(q,"paddling") for q in c),
                serverPaddle=ranges(t for t,q in s.items() if yes(q,"paddling")),
                serverDriver=ranges(t for t,q in s.items() if yes(q,"authoritative")),
                tracked=segment(1221,1602),flooding=segment(1354,1602),
                rowing=[segment(1456,1470),segment(1557,1586)],unpiloted=segment(1602,1721),
                warnings=[line for line in LOG if "moved wrongly!" in line])


def animals(folder):
    traces = defaultdict(dict)
    geometry = Counter()
    for r in read(folder/"entities.csv"):
        if r["species"] not in {"sheep","cow","villager","player","oak_boat"}: continue
        geometry["rows"]+=1
        bed,top = float(r["bed"]),float(r["surface"])
        geometry["feetMismatch"]+=int((bed<=float(r["y"])<top)!=yes(r,"floodFeet"))
        geometry["eyeMismatch"]+=int((bed<=float(r["eyeY"])<top)!=yes(r,"floodEyes"))
        traces[r["id"]][int(r["tick"])]=r
    totals = defaultdict(Counter)
    subjects, anomalies = {}, []
    for key,stream in traces.items():
        seq = list(stream.values())
        kind = seq[0]["species"]
        stats = Counter()
        for t,q in stream.items():
            k = stream.get(t-1)
            if not k or int(k["entityTick"])+1 != int(q["entityTick"]): continue
            if any(yes(r,"realBox") or yes(r,"passenger") or not yes(r,"entityTicking") or
                   not yes(r,"alive") for r in [k,q]): continue
            prev,now,flag = yes(k,"floodFeet"),yes(q,"floodFeet"),yes(q,"inWater")
            cell = float(k["bed"])<=float(k["y"])<float(k["cellSurface"])
            stats["eligible"]+=1
            stats["priorPositionMismatch"]+=int(prev!=flag)
            stats["priorCellCenterMismatch"]+=int(cell!=flag)
            if prev==now:
                stats["stableWet" if now else "stableDry"]+=1
                if now!=flag:
                    stats["stableMismatch"]+=1
                    anomalies.append(dict(tick=t,id=key,feet=now,inWater=flag,Y=q["y"],surface=q["surface"],
                                          fluidHeight=q["fluidHeight"],box=q["floodBox"]))
            else:
                stats["entries" if now else "exits"]+=1
                stats["edgePriorMatch"]+=int(prev==flag)
                stats["edgeCurrentMatch"]+=int(now==flag)
            if yes(k,"floodEyes")!=yes(q,"floodEyes"):
                stats["eyeTransitions"]+=1
                stats["eyePriorMatch"]+=int(yes(k,"floodEyes")==yes(q,"eyeWater"))
            if yes(k,"floodEyes") and yes(q,"floodEyes"):
                stats["wetEyePairs"]+=1
                stats["airLoss"]+=int(int(q["air"])<int(k["air"]))
        subjects[key] = dict(kind=kind,stats=stats,
                             aliveAll=all(yes(r,"alive") for r in seq),minAir=min(int(r["air"]) for r in seq),
                             underwaterTicks=sum(yes(r,"eyeWater") for r in seq),
                             wetTicks=sum(yes(r,"floodFeet") for r in seq),
                             maxTravel=max(horizontal(seq[0],r) for r in seq))
        totals[kind].update(stats)
        if kind in {"cow","sheep"}: totals["cowAndSheep"].update(stats)
    pl = traces["48"]
    timeline = {k:ranges(t for t,r in pl.items() if yes(r,k))
                for k in ["passenger","floodFeet","floodEyes","inWater","eyeWater","swimming"]}
    return dict(subjects=subjects,totals=dict(totals),stableMismatches=anomalies,player=timeline,geometry=geometry),traces


def wind(trace):
    # Reconstruct the local vertical term using the logged, rounded wind and the observed positions.
    # This is a consistency check, not a replay of either the AI or a fictional trajectory.
    direction = next(re.search(r"wind=([-0-9.]+),([-0-9.]+)",line) for line in LOG
                     if "active=compound" in line and "wind=" in line)
    wx,wz = map(float,direction.groups())
    result = []
    for t in range(1423,1469):
        r,k = trace[t],trace[t-1]
        assert not any(yes(r,q) for q in ["onGround","floodFeet","floodBox","realBox","jumping","inWater"])
        age = int(r["age"])
        seconds = age*.05
        x,y,z = xyz(r)
        dx = 2671.5 + wx*14*math.sin(seconds*.087)-wz*7*math.sin(seconds*.19)-x
        dz = 1826.5 + wz*14*math.sin(seconds*.087)+wx*7*math.sin(seconds*.19)-z
        d = math.hypot(dx,dz)
        base = (y-float(k["y"])-.08)*.9800000190734863
        gap = float(r["feetGroundGap"])
        predicted = .118*min(1,(age-100)/95)*(1-max(1,d)/38) if gap<1.3 else 0
        result.append(dict(tick=t,age=age,x=x,y=y,z=z,gap=gap,coreDistance=d,vy=float(r["dy"]),
                           gravityAndDamping=base,predictedWind=predicted,error=float(r["dy"])-base-predicted))
    table("delta-cow691.csv", result)
    return dict(wind=[wx,wz],frames=len(result),peakGap=max(r["gap"] for r in result),
                coreDistance=[min(r["coreDistance"] for r in result),max(r["coreDistance"] for r in result)],
                upwardImpulseTicks=sum(r["predictedWind"]>0 for r in result),
                maxAbsError=max(abs(r["error"]) for r in result),
                meanAbsError=statistics.fmean(abs(r["error"]) for r in result),
                meanWithoutWind=statistics.fmean(abs(r["vy"]-r["gravityAndDamping"]) for r in result))


if __name__=="__main__":
    first,_ = animals(BREACH)
    second,traces = animals(HELM)
    result = dict(jar=json.loads((BASE/"setup.json").read_text(encoding="utf-8"))["sha256"]["Littoral-World-3.0.0.jar"],
                  breach=frames(BREACH),helm=frames(HELM),barrier=barrier(),boat=boat(),breachActors=first,
                  helmActors=second,dryCow691=wind(traces["691"]),
                  eventReceipts=[line for line in LOG if "Safe drain age=" in line or " ended age=" in line])
    path = OUT/"delta-detail.json"
    path.write_text(json.dumps(result,ensure_ascii=False,indent=2,allow_nan=False)+"\n", encoding="utf-8")
    print(path)
