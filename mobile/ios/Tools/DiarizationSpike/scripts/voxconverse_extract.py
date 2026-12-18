import sys, io, pyarrow.parquet as pq, soundfile as sf, numpy as np
pf = pq.ParquetFile(sys.argv[1]); print(pf.schema_arrow)
out = sys.argv[2]; want = set(sys.argv[3:])
for b in pf.iter_batches(batch_size=4, columns=None):
    for row in b.to_pylist():
        a = row['audio']; name = (a.get('path') or '').split('/')[-1].split('.')[0]
        n = len(row.get('timestamps_start') or [])
        print(name, n, len(set(row.get('speakers') or [])))
        if name in want or '*' in want:
            data, sr = sf.read(io.BytesIO(a['bytes']), dtype='float32')
            if data.ndim > 1: data = data.mean(1)
            if sr != 16000:
                from scipy.signal import resample_poly; from math import gcd
                g = gcd(sr, 16000); data = resample_poly(data, 16000//g, sr//g).astype('float32')
            sf.write(f"{out}/{name}.wav", data, 16000, subtype='PCM_16')
