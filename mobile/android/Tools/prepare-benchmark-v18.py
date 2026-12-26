#!/usr/bin/env python3
"""Freeze an Android comparison corpus from the iOS fixtures and optional pinned public speech."""

import argparse
import hashlib
import json
from pathlib import Path
import shutil
import sys
import tempfile
from urllib.parse import urlparse
from unittest.mock import patch
import wave

ROOT = Path(__file__).resolve().parents[3]
sys.path.insert(0, str(ROOT / 'mobile/ios/Tools'))
import benchmark_audio as synth
import benchmark_note_probes as note
import benchmark_public_speech as public

# LFS object SHA-256 from the pinned VoxPopuli test-shard responses.
PUBLIC_SHARDS = {
    'en': '02cc7290425ddb95beeabda1d1e81e5e068cd7a25380bcf1fb69071b62610ffa',
    'it': '4a4bdc55c7176da14d7c70303742993b488489660fe50c50741dbfa4efaee046',
}


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def dump(path, data):
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')


def run_tool(module, *args):
    with patch.object(sys, 'argv', [module.__file__, *map(str, args)]):
        module.main()


def save_utterances(audio, rows, **metadata):
    dump(audio.with_suffix('.utterances.json'), dict(sha256=digest(audio), utterances=rows, **metadata))


def save_pcm(path, pcm):
    with wave.open(str(path), 'wb') as out:
        out.setparams((1, 2, synth.RATE, 0, 'NONE', 'not compressed'))
        out.writeframes(pcm)


def split_public(mixed):
    source = json.loads(mixed.with_suffix('.json').read_text(encoding='utf-8'))
    if source['sha256'] != digest(mixed) or source['revision'] != public.REVISION or source['dataset'] != public.REPO:
        raise ValueError('Public mix does not match the pinned iOS source/manifest')
    for language in ('it', 'en'):
        audio = mixed.with_name(f'voxpopuli-{language}.wav')
        rows, pcm = [], bytearray()
        with wave.open(str(mixed), 'rb') as reader:
            if (reader.getnchannels(), reader.getsampwidth(), reader.getframerate()) != (1, 2, synth.RATE):
                raise ValueError('Expected the iOS 16 kHz mono PCM format')
            for row in source['utterances']:
                if row['language'] != language:
                    continue
                start = round(row['start'] * synth.RATE)
                frames = round(row['end'] * synth.RATE) - start
                reader.setpos(start)
                clip = reader.readframes(frames)
                if len(clip) != frames * 2:
                    raise ValueError('Utterance extends past end of public mix')
                begin = len(pcm) // 2
                rows.append(dict(row, start=begin / synth.RATE, end=(begin + frames) / synth.RATE))
                pcm.extend(clip)
                pcm.extend(bytes(synth.RATE))  # match the original half-second gap
        if not rows:
            raise ValueError(f'No public speech in {language}')
        save_pcm(audio, pcm)
        audio.with_suffix('.txt').write_text('\n'.join(row['text'] for row in rows) + '\n', encoding='utf-8')
        save_utterances(audio, rows, dataset=public.REPO, revision=public.REVISION,
                        source_audio_sha256=source['sha256'], license_and_use=source['license_and_use'])


# Long runs are synthetic and use approximate slot boundaries; the native WER over the
# entire transcript is independent of these bins. A seam cue uses its own exact start.
def long_utterances(audio, fixture, reference):
    rows = []
    cues = {cue['boundary_seconds']: cue for cue in fixture['boundary_cues']}
    for index, chunk in enumerate(range(0, fixture['seconds'], 26)):
        for start, language in ((chunk + 6, index % 2), (chunk + 15, 1 - index % 2)):
            if start < fixture['seconds']:
                rows.append((start, language))
        if chunk + 26 in cues:
            rows.append((cues[chunk + 26]['cue_start_seconds'], index % 2))
    if len(rows) != len(reference):
        raise ValueError(f'Unexpected iOS schedule for {audio.name}')
    save_utterances(audio, [dict(start=start, end=rows[i + 1][0] if i + 1 < len(rows) else fixture['seconds'],
                                 language=('en', 'it')[language], text=reference[i])
                            for i, (start, language) in enumerate(rows)],
                    timing='Synthetic slots: ends are the next slot start, not actual last word times')


def make_switch(out):
    specs = [
        (2, 'en', 'Maria did not approve the request for seventeen boxes.'),
        (11, 'en', 'Please bring the blue folder before the afternoon meeting.'),
        (21, 'en', 'Daniel will call on Thursday, not on Friday.'),
        (25, 'it', 'Non chiamate Lucia prima delle nove e venti.'),
        (34, 'it', 'Martina ha contato ventisette scatole, non trentasette.'),
        (42, 'it', 'Il gruppo ha spostato la riunione nella sala verde.'),
        (48, 'it', 'Non lasciate aperta la porta.'),
        (53, 'en', 'Please send the new number to Daniel: thirty-two.'),
        (62, 'en', 'The second delivery will not arrive on Monday.'),
        (70, 'en', 'Put the orange notebook beside the window.'),
    ]
    audio = out / 'switch-en-it-en.wav'
    with tempfile.TemporaryDirectory(dir=out) as tmp:
        lines, rows = [], []
        for index, (start, language, text) in enumerate(specs):
            samples = synth.voice(text, {'en': 'Samantha', 'it': 'Alice'}[language], Path(tmp) / f'{index}.wav')
            end = start + len(samples) / synth.RATE
            seam = 26 if start == 25 else None
            if seam is not None and end <= seam:
                raise ValueError('The Italian utterance must cross the 26 s seam')
            lines.append((start, text, samples, seam))
            rows.append(dict(start=start, end=end, language=language, text=text))
        cues = synth.create_wav(audio, 78, lines, noisy=False)
    save_utterances(audio, rows, timing='Exact slots of synthesized audio, not linguistic word timings')
    dump(audio.with_suffix('.cues.json'), [dict(audio=audio.name, sha256=digest(audio),
                                               reference=audio.with_suffix('.txt').name, boundary_cues=cues)])


def freeze(out, existing, shards):
    out.mkdir(parents=True, exist_ok=False)
    synthetic = out / 'synthetic'
    if existing:
        shutil.copytree(existing, synthetic)
    else:
        run_tool(synth, synthetic)
    fixtures = json.loads((synthetic / 'manifest.json').read_text(encoding='utf-8'))
    for fixture in fixtures:
        audio = synthetic / fixture['audio']
        if digest(audio) != fixture['sha256']:
            raise ValueError(f'Synthetic input does not match the iOS manifest: {audio}')
        rows = (synthetic / fixture['reference']).read_text(encoding='utf-8').splitlines()
        if fixture['noise']:
            long_utterances(audio, fixture, rows)
        else:
            save_utterances(audio, [dict(start=0, end=7, language='en', text=rows[0]),
                                    dict(start=7, end=16.2, language='it', text=rows[1])])
    run_tool(note, synthetic / 'note.m4a', out / 'note')
    for audio in sorted((out / 'note').glob('*.wav')):
        rows = audio.with_suffix('.txt').read_text(encoding='utf-8').splitlines()
        with wave.open(str(audio), 'rb') as probe:
            end = probe.getnframes() / probe.getframerate()
        spans = [(0, min(end, 7), 'en'), (7, end, 'it')]
        save_utterances(audio, [dict(start=lo, end=hi, language=lang, text=text)
                                for (lo, hi, lang), text in zip(spans[:len(rows)], rows, strict=True)])
    probes = out / 'control'
    probes.mkdir()
    silence = probes / 'silence-54s.wav'
    save_pcm(silence, bytes(54 * synth.RATE * 2))
    silence.with_suffix('.txt').write_text('', encoding='utf-8')
    make_switch(probes)
    if shards:
        for language, sha in PUBLIC_SHARDS.items():
            if digest(shards / f'{language}.parquet') != sha:
                raise ValueError(f'{language}.parquet is not the pinned VoxPopuli shard')

        def local_parquet(url):
            language = Path(urlparse(url).path).parent.name
            return (shards / f'{language}.parquet').open('rb')

        # Reuse the pinned iOS excerpt selection; local shards avoid costly HTTP range retries.
        with patch.object(public, 'HTTPRangeFile', local_parquet):
            run_tool(public, out / 'public')
        mixed = out / 'public/voxpopuli-en-it.wav'
        split_public(mixed)
    manifest = []
    for path in sorted(p for p in out.rglob('*') if p.is_file()):
        manifest.append(f'{digest(path)}  {path.relative_to(out).as_posix()}')
    (out / 'SHA256SUMS').write_text('\n'.join(manifest) + '\n', encoding='utf-8')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path, help='New directory under the local scratch benchmark root')
    parser.add_argument('--synthetic', type=Path, help='Reuse the three generated iOS fixtures and manifest')
    parser.add_argument('--public-shards', type=Path, help='Directory with both pinned VoxPopuli test shards: it.parquet and en.parquet')
    args = parser.parse_args()
    freeze(args.output, args.synthetic, args.public_shards)


if __name__ == '__main__':
    main()
