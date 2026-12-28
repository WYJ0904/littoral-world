"""Attribute recorded frames to actual simulated game ticks, with no interpolation."""
import csv,json,math,statistics,sys
from pathlib import Path

def subset(values):
    n=len(values)
    if not n:return None
    a=sorted(values)
    return dict(n=n,mean=statistics.fmean(a),sd=statistics.pstdev(a),
                p95=a[math.ceil(.95*n)-1],p99=a[math.ceil(.99*n)-1],peak=a[-1])
def scan(root):
    out={}
    for file in sorted(root.glob('activity-*.csv')):
        label=file.stem[9:]
        info=json.loads((root/f'perf-{label}.json').read_text())
        assert not info['interruptedLoops'] and not info['dropped']
        end=info['end']['monoNs']-info['begin']['monoNs']
        present=[int(x['start_ns']) for x in csv.DictReader((root/f'perf-{label}.csv').open()) if x['kind']=='present']
        ticks=[{k:int(v) for k,v in row.items()} for row in csv.DictReader(file.open())]
        frames=[(a,b,(b-a)*1e-6) for a,b in zip(present,present[1:])]
        admitted=[row for row in ticks if row['rigidObjects'] or row['newCells']]
        wet=[row for row in ticks if row['wetColumns']]
        both=[row for row in wet if row['rigidObjects'] or row['newCells']]
        def window(rows):
            if not rows:return None
            # Continuous host-time span, including the gaps between active ticks.
            lo=max(0,rows[0]['startNs']);last=ticks.index(rows[-1])
            hi=min(end,ticks[last+1]['startNs'] if last+1<len(ticks) else end)
            seq=[dt for a,b,dt in frames if lo<=a<b<hi]
            return dict(affectedTicks=len(rows),duration_s=(hi-lo)*1e-9,
                        intervals=subset(seq),fps=(sum(lo<=t<hi for t in present)*1e9/(hi-lo)),
                        mspt=subset([(r['endNs']-r['startNs'])*1e-6 for r in rows]),
                        rigidMs=subset([r['rigidStepNs']*1e-6 for r in rows]))
        out[label]=dict(launch=sum(x['newCells'] for x in ticks),
                        peakMoving=max(x['rigidObjects'] for x in ticks),
                        peakWet=max(x['wetColumns'] for x in ticks),
                        explosions=ticks[-1]['totalExplosions']-ticks[0]['totalExplosions'],
                        motion=window(admitted),flood=window(wet),overlap=window(both))
    (root/'activity-summary.json').write_text(json.dumps(out,indent=2))
    for key,d in out.items():
        print(key,'cells',d['launch'],'peak',d['peakMoving'],'peakWet',d['peakWet'],'blasts',d['explosions'])
        for sub in ['motion','flood','overlap']:
            r=d[sub]
            if r:print(sub, r['affectedTicks'],f"{r['duration_s']:.2f}s {r['fps']:.2f}fps", 'step',f"{r['rigidMs']['mean']:.3f}ms p95={r['rigidMs']['p95']:.3f}ms")
if __name__=='__main__':
    for location in sys.argv[1:]:scan(Path(location))
