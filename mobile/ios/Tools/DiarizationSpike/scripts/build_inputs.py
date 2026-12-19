"""Build benchmark inputs (10 min, 60 min loop, phone-band) from VoxConverse evtyi + its RTTM."""
import soundfile as sf, numpy as np, sys
from scipy.signal import resample_poly, butter, sosfilt
D='data'; R=f'{D}/voxconverse-rttm/dev'
def rttm(name): return [(float(l.split()[3]), float(l.split()[4]), l.split()[7]) for l in open(f'{R}/{name}.rttm')]
def write_rttm(path, name, turns):
    with open(path,'w') as f:
        for s,d,spk in turns: f.write(f"SPEAKER {name} 1 {s:.3f} {d:.3f} <NA> <NA> {spk} <NA> <NA>\n")
x, sr = sf.read(f'{D}/vox/evtyi.wav', dtype='float32'); ref = rttm('evtyi'); L = len(x)/sr
# 10 minutes: cut at 600 s
cut=600.0
t10=[(s,min(d,cut-s),k) for s,d,k in ref if s<cut]
sf.write(f'{D}/evtyi-10min.wav', x[:int(cut*sr)], sr, subtype='PCM_16'); write_rttm(f'{D}/evtyi-10min.rttm','evtyi-10min',t10)
# 60 minutes: loop whole file
reps=int(np.ceil(3600/L)); y=np.tile(x,reps)[:3600*sr]; t60=[]
for r in range(reps):
    for s,d,k in ref:
        s2=s+r*L
        if s2<3600: t60.append((s2,min(d,3600-s2),k))
sf.write(f'{D}/evtyi-60min.wav', y, sr, subtype='PCM_16'); write_rttm(f'{D}/evtyi-60min.rttm','evtyi-60min',t60)
# phone band: 8 kHz, 300-3400 Hz band-pass, mu-law-ish quantisation, back to 16k
p=resample_poly(x[:int(cut*sr)],1,2); sos=butter(6,[300,3400],btype='band',fs=8000,output='sos'); p=sosfilt(sos,p)
mu=255; c=np.sign(p)*np.log1p(mu*np.abs(np.clip(p,-1,1)))/np.log1p(mu); c=np.round(c*127)/127
p=np.sign(c)*((1+mu)**np.abs(c)-1)/mu; p=resample_poly(p,2,1).astype('float32')
sf.write(f'{D}/evtyi-10min-phone.wav', p, sr, subtype='PCM_16'); write_rttm(f'{D}/evtyi-10min-phone.rttm','evtyi-10min-phone',t10)
print(L, reps, len(t10), len(t60))
