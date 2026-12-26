#!/usr/bin/env python3
"""Run real pinned ASR weights on frozen media on the local Mac, not an Android adapter or a fixture."""

import argparse
import array
import importlib.util
import json
from pathlib import Path
import platform
import subprocess
import sys
import tempfile
import time
import wave

spec = importlib.util.spec_from_file_location('android_score', Path(__file__).with_name('score-run.py'))
scorer = importlib.util.module_from_spec(spec)
spec.loader.exec_module(scorer)
from score_transcript import inspect_cues, score, words
from hashlib import file_digest

RATE = 16000
WINDOW = 26 * RATE
CATALOG = Path(__file__).resolve().parents[1] / 'app/src/main/assets/models.json'
ENGINES = ('whisper-base-q5_1', 'whisper-small-q5_1', 'parakeet-v3-int8')


def digest(path):
    with path.open('rb') as stream:
        return file_digest(stream, 'sha256').hexdigest()


def pcm(path):
    return subprocess.check_output(['ffmpeg', '-v', 'error', '-i', str(path), '-ac', '1', '-ar', str(RATE),
                                    '-f', 's16le', 'pipe:1'])


def whisper_json(path):
    # The CLI can emit partial UTF-8 byte tokens. Keep the run inspectable without
    # silently treating a lossy decode as a clean result.
    raw = path.read_bytes().decode('utf-8', errors='surrogateescape')
    invalid_bytes = sum(0xDC80 <= ord(char) <= 0xDCFF for char in raw)
    if invalid_bytes:
        raw = ''.join('\ufffd' if 0xDC80 <= ord(char) <= 0xDCFF else char for char in raw)
    return json.loads(raw), invalid_bytes


def whisper(exe, model, audio, threads, log, tmp):
    command = [str(exe), '-m', str(model), '-t', str(threads), '-l', 'auto', '-ng', '-fa',
               '-mc', '0', '-nf', '-bo', '1', '-bs', '1', '-oj']
    files = []
    for i, start in enumerate(range(0, len(audio), WINDOW * 2)):
        path = Path(tmp) / f'{i:04d}.wav'
        with wave.open(str(path), 'wb') as out:
            out.setparams((1, 2, RATE, 0, 'NONE', 'not compressed'))
            out.writeframes(audio[start:start + WINDOW * 2])
        files.append(path)
    started = time.monotonic()
    subprocess.run(command + list(map(str, files)), stdout=log, stderr=subprocess.STDOUT, check=True)
    elapsed = time.monotonic() - started
    segments, languages, invalid_windows = [], [], []
    for i, path in enumerate(files):
        result, invalid_bytes = whisper_json(path.with_suffix('.wav.json'))
        if invalid_bytes:
            invalid_windows.append(dict(window=i, invalid_utf8_bytes=invalid_bytes))
        languages.append(result['result']['language'])
        for s in result['transcription']:
            offsets = s['offsets']
            segments.append(dict(start=i * 26 + offsets['from'] / 1000, end=i * 26 + offsets['to'] / 1000,
                                 text=s['text'].strip()))
    return dict(segments=segments, window_languages=languages, wall_seconds=elapsed, command=command,
                invalid_utf8_windows=invalid_windows)


def tdt_words(result, offset):
    if not result.tokens or not len(result.tokens) == len(result.timestamps) == len(result.durations):
        return []
    grouped = []
    for token, start, duration in zip(result.tokens, result.timestamps, result.durations, strict=True):
        if token.startswith(('▁', ' ')) or not grouped:
            grouped.append(dict(word=token.lstrip('▁ '), start=offset + start, end=offset + start + duration))
        else:
            grouped[-1]['word'] += token
            grouped[-1]['end'] = max(grouped[-1]['end'], offset + start + duration)
    return grouped if words(' '.join(w['word'] for w in grouped)) == words(result.text) else []


def parakeet(weights, audio, threads):
    import sherpa_onnx

    started = time.monotonic()
    engine = sherpa_onnx.OfflineRecognizer.from_transducer(
        str(weights / 'encoder.int8.onnx'), str(weights / 'decoder.int8.onnx'), str(weights / 'joiner.int8.onnx'),
        str(weights / 'tokens.txt'), provider='cpu', num_threads=threads, sample_rate=RATE, feature_dim=80,
        model_type='nemo_transducer', decoding_method='greedy_search')
    segments, languages = [], []
    for i, start in enumerate(range(0, len(audio), WINDOW * 2)):
        raw = array.array('h', audio[start:start + WINDOW * 2])
        if sys.byteorder != 'little':
            raw.byteswap()
        stream = engine.create_stream()
        stream.accept_waveform(RATE, [sample / 32768 for sample in raw])
        engine.decode_stream(stream)
        result = stream.result
        languages.append(result.lang or None)
        if result.text.strip():
            t, d = result.timestamps, result.durations
            start_s = min(t, default=0)
            end_s = max((x + y for x, y in zip(t, d)), default=len(raw) / RATE)
            segments.append(dict(text=result.text.strip(), start=i * 26 + start_s, end=i * 26 + end_s,
                                 words=tdt_words(result, i * 26)))
    return dict(segments=segments, window_languages=languages, wall_seconds=time.monotonic() - started,
                runtime=sherpa_onnx.__version__)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('corpus', type=Path)
    parser.add_argument('weights', type=Path, help='weights subdirectory from make-model-packs.py')
    parser.add_argument('output', type=Path, help='New local output directory')
    parser.add_argument('inputs', nargs='+', help='Media paths relative to corpus')
    parser.add_argument('--engine', choices=ENGINES, required=True)
    parser.add_argument('--whisper-cli', type=Path)
    parser.add_argument('--threads', type=int, default=4)
    args = parser.parse_args()
    if args.engine.startswith('whisper') and not args.whisper_cli:
        parser.error('--whisper-cli is required for Whisper')
    pins = {m['id']: m for m in json.loads(CATALOG.read_text(encoding='utf-8'))}
    pin = pins[args.engine]
    weights = args.weights / args.engine
    for entry in pin['files']:
        if digest(weights / entry['name']) != entry['sha256']:
            parser.error(f'Model file does not match the catalog: {entry["name"]}')
    expected = {name: sha for sha, name in (line.split('  ', 1) for line in
                (args.corpus / 'SHA256SUMS').read_text(encoding='utf-8').splitlines())}
    args.output.mkdir(parents=True, exist_ok=False)
    for name in args.inputs:
        audio = args.corpus / name
        reference = audio.with_suffix('.txt')
        for path in (audio, reference):
            if expected.get(path.relative_to(args.corpus).as_posix()) != digest(path):
                parser.error(f'Not an intact member of the frozen corpus: {path}')
        raw = pcm(audio)
        target = args.output / audio.stem
        if args.engine.startswith('whisper'):
            with target.with_suffix('.log').open('wb') as log, tempfile.TemporaryDirectory(dir=args.output) as tmp:
                result = whisper(args.whisper_cli, weights / pin['files'][0]['name'], raw, args.threads, log, tmp)
        else:
            result = parakeet(weights, raw, args.threads)
        segments = result['segments']
        text = reference.read_text(encoding='utf-8')
        result.update(audio=name, audio_sha256=expected[name], platform=platform.platform(), model_pin=pin,
                      settings=dict(threads=args.threads, windows='disjoint 26 s', resample='FFmpeg mono 16 kHz PCM'),
                      schema='desktop-probe-v18', **score(text, ' '.join(s['text'] for s in segments)))
        result['wall_rtf'] = result['wall_seconds'] / (len(raw) / (RATE * 2))
        fixtures = audio.parent / 'manifest.json'
        if not fixtures.exists():
            fixtures = audio.with_suffix('.cues.json')
        if fixtures.exists():
            for f in json.loads(fixtures.read_text(encoding='utf-8')):
                if f['audio'] == audio.name:
                    result['boundary_cues'] = inspect_cues(segments, f)
        sidecar = audio.with_suffix('.utterances.json')
        if not sidecar.exists():
            sidecar = audio.with_suffix('.json')
        if sidecar.exists():
            result['utterances'], result['timed_utterance_totals_by_language'] = scorer.score_utterances(
                scorer.read_json(sidecar), expected[name], text, segments)
        target.with_suffix('.json').write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
        print(f'{name}: wall={result["wall_seconds"]:.2f} s WER={result["wer"]}', flush=True)


if __name__ == '__main__':
    main()
