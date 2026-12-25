"""Transcribe with local parakeet-mlx v3 (cached) -> desktop interchange JSON (segments with start/end/text)."""
import sys, json
from parakeet_mlx import from_pretrained
m = from_pretrained("mlx-community/parakeet-tdt-0.6b-v3")
for path in sys.argv[1:]:
    r = m.transcribe(path, chunk_duration=120, overlap_duration=15)
    segs = [dict(id=i, start=round(s.start,3), end=round(s.end,3), text=s.text.strip()) for i,s in enumerate(r.sentences)]
    out = path.rsplit('.',1)[0] + '.transcript.json'
    json.dump(dict(language="auto", duration=segs[-1]['end'] if segs else 0, numSegments=len(segs), speakers=[], segments=segs), open(out,'w'), ensure_ascii=False, indent=1)
    print(path, len(segs), flush=True)
