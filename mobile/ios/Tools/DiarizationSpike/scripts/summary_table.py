"""Markdown rows: input | speakers hyp/ref | DER | DER@0.25 | miss/FA/conf | segment accuracy | wall | RTF | peak."""
import json, sys, os
sys.path.insert(0, os.path.dirname(__file__)); from score_diarization import score
R = 'data/voxconverse-rttm/dev'
def ref_for(name):
    stem = name.split('.')[0]
    return f'data/{stem}.rttm' if os.path.exists(f'data/{stem}.rttm') else f'{R}/{stem}.rttm'
for path in sys.argv[1:]:
    h = json.load(open(path)); a = score(path, ref_for(os.path.basename(path))); b = score(path, ref_for(os.path.basename(path)), 0.25)
    peak = h.get('peakFootprintBytes') or h.get('peakRssBytes')
    seg = f"{a['segmentAccuracy']:.1%} ({a['segmentsScored']})" if 'segmentAccuracy' in a else '—'
    print(f"| {os.path.basename(path).split('.diar')[0]} | {h['audioSeconds']:.0f} s | {a['hypSpeakers']}/{a['refSpeakers']} | {a['DER']:.1%} | {b['DER']:.1%} | "
          f"{a['miss']:.1%} / {a['falseAlarm']:.1%} / {a['confusion']:.1%} | {seg} | {h['diarizeWallSeconds']:.1f} s | {h['realTimeFactor']:.4f} | {(peak or 0)/1e6:.0f} MB |")
