"""Score diarization output (FluidAudio or sherpa JSON with turns[] and segments[]) against an RTTM.
DER is frame-based (10 ms), overlap counted, optimal 1:1 speaker mapping; reported with no collar and a 0.25 s collar.
Segment accuracy: a transcript segment is correct when its assigned speaker maps to the reference speaker
with most overlap in that segment (segments with no reference speech are skipped)."""
import json, sys, numpy as np
from scipy.optimize import linear_sum_assignment
F = 100
def load_rttm(p): return [(float(l.split()[3]), float(l.split()[3])+float(l.split()[4]), l.split()[7]) for l in open(p) if l.strip()]
def grid(turns, n, names):
    m = np.zeros((len(names), n), bool)
    for s, e, k in turns: m[names.index(k), int(round(s*F)):int(round(e*F))] = True
    return m
def score(hyp_json, ref_rttm, collar=0.0):
    h = json.load(open(hyp_json)); ref = load_rttm(ref_rttm)
    hyp = [(t['start'], t['end'], t['speaker']) for t in h['turns']]
    n = int(np.ceil(max([e for _, e, _ in ref] + [e for _, e, _ in hyp]) * F)) + 1
    rn = sorted({k for *_, k in ref}); hn = sorted({k for *_, k in hyp})
    R = grid(ref, n, rn); H = grid(hyp, n, hn)
    keep = np.ones(n, bool)
    if collar:
        c = int(collar*F)
        for s, e, _ in ref:
            for b in (int(round(s*F)), int(round(e*F))): keep[max(0, b-c):b+c] = False
    R, H = R[:, keep], H[:, keep]
    co = (R[:, None, :] & H[None, :, :]).sum(2)
    ri, hi = linear_sum_assignment(-co); mapping = {hn[j]: rn[i] for i, j in zip(ri, hi)}
    nr, nh = R.sum(0), H.sum(0)
    total = nr.sum(); miss = np.maximum(nr-nh, 0).sum(); fa = np.maximum(nh-nr, 0).sum()
    correct = co[ri, hi].sum(); conf = np.minimum(nr, nh).sum() - correct
    over = (nr > 1)
    out = dict(DER=(miss+fa+conf)/total, miss=miss/total, falseAlarm=fa/total, confusion=conf/total,
               refSpeakers=len(rn), hypSpeakers=len(hn), overlapShare=over.sum()/max(1,(nr>0).sum()))
    if h.get('segments') and not collar:
        ok = tot = wok = wtot = 0
        for sg in h['segments']:
            a, b = int(round(sg['start']*F)), int(round(sg['end']*F))
            cover = R[:, a:b].sum(1) if b > a else np.zeros(len(rn))
            if cover.sum() == 0: continue
            truth = rn[int(cover.argmax())]; good = mapping.get(sg.get('speaker')) == truth
            ok += good; tot += 1; wok += good*(b-a); wtot += (b-a)
        out.update(segmentAccuracy=ok/tot, segmentAccuracyByTime=wok/wtot, segmentsScored=tot)
    return out
if __name__ == '__main__':
    for hyp, ref in zip(sys.argv[1::2], sys.argv[2::2]):
        a = score(hyp, ref); b = score(hyp, ref, 0.25)
        print(f"{hyp.split('/')[-1]}: DER {a['DER']:.1%} (miss {a['miss']:.1%} FA {a['falseAlarm']:.1%} conf {a['confusion']:.1%}) | "
              f"DER@0.25 {b['DER']:.1%} | spk {a['hypSpeakers']}/{a['refSpeakers']} | overlap {a['overlapShare']:.1%}"
              + (f" | seg acc {a['segmentAccuracy']:.1%} ({a['segmentsScored']}) by time {a['segmentAccuracyByTime']:.1%}" if 'segmentAccuracy' in a else ''))
