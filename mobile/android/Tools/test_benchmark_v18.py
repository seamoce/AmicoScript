"""Local, device-free checks; JSON fixtures test the scorer, not transcription quality."""

import importlib.util
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from types import SimpleNamespace
import unittest
import wave

HERE = Path(__file__).resolve().parent


def load(name):
    spec = importlib.util.spec_from_file_location(name, HERE / f'{name}.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


prepare = load('prepare-benchmark-v18')
scorer = load('score-run')
desktop = load('desktop-benchmark-v18')


class BenchmarkV18Tests(unittest.TestCase):
    def test_whisper_cli_invalid_utf8_is_reported(self):
        base = Path.home() / 'dev/agents/scratch/amico-play/benchmark-v18'
        base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as scratch:
            path = Path(scratch) / 'result.json'
            path.write_bytes(b'{"text":"ciao\x89"}')
            self.assertEqual(desktop.whisper_json(path), ({'text': 'ciao\ufffd'}, 1))

    def test_tdt_words_require_matching_recognized_text(self):
        result = SimpleNamespace(tokens=['▁Ci', 'ao', ' Lucia'], timestamps=[1, 1.25, 2],
                                 durations=[.25, .25, .5], text='Ciao Lucia')
        self.assertEqual(desktop.tdt_words(result, 26), [dict(word='Ciao', start=27, end=27.5),
                                                        dict(word='Lucia', start=28, end=28.5)])
        result.text = 'Another text'
        self.assertEqual(desktop.tdt_words(result, 26), [])

    def test_public_split_preserves_pcm_and_attribution(self):
        base = Path.home() / 'dev/agents/scratch/amico-play/benchmark-v18'
        base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as scratch:
            mixed = Path(scratch) / 'voxpopuli-en-it.wav'
            prepare.save_pcm(mixed, b'\x11\x00' * 16000 + b'\x22\x00' * 16000)
            rows = [dict(language=lang, start=i, end=i + 1, text=word, speaker_id=i)
                    for i, (lang, word) in enumerate([('en', 'Hello'), ('it', 'Ciao')])]
            prepare.dump(mixed.with_suffix('.json'), dict(dataset=prepare.public.REPO, revision=prepare.public.REVISION,
                         sha256=prepare.digest(mixed), utterances=rows, license_and_use='fixture'))
            prepare.split_public(mixed)
            for i, lang in enumerate(('en', 'it')):
                audio = mixed.with_name(f'voxpopuli-{lang}.wav')
                sidecar = scorer.read_json(audio.with_suffix('.utterances.json'))
                self.assertEqual(sidecar['sha256'], prepare.digest(audio))
                self.assertEqual(sidecar['utterances'], [dict(rows[i], start=0, end=1)])
                with wave.open(str(audio), 'rb') as reader:
                    self.assertEqual(reader.readframes(1), (b'\x11\x00', b'\x22\x00')[i])
                    self.assertEqual(reader.getnframes(), 24000)

    def test_timing_bins_preserve_language_and_count_empty_utterance(self):
        cues = [dict(start=0, end=1, language='en', text='Not thirteen'),
                dict(start=1, end=3, language='it', text='Ciao Lucia')]
        segments = [dict(start=0, end=2, text='Not thirteen', words=[
            dict(start=.1, end=.2, word='Not'), dict(start=.5, end=1.5, word='thirteen')])]
        rows, totals = scorer.score_utterances(dict(sha256='test', utterances=cues), 'test', 'Not thirteen Ciao Lucia', segments)
        self.assertEqual(rows[1]['heard'], 'thirteen')  # exact midpoint goes into the next bin
        self.assertEqual(totals['en']['wer'], .5)
        self.assertEqual(totals['it']['wer'], 1)
        _, empty = scorer.score_utterances(dict(sha256='test', utterances=cues), 'test', 'Not thirteen Ciao Lucia', [])
        self.assertEqual(empty['it']['empty_utterances'], 1)
        for document, reference in [(dict(utterances=cues), 'Not thirteen Ciao Lucia'),
                                    (dict(sha256='test', utterances=cues), 'Not thirteen'),
                                    (dict(sha256='test', utterances=[cues[0], dict(cues[1], start=.8)]),
                                     'Not thirteen Ciao Lucia')]:
            with self.assertRaises(ValueError):
                scorer.score_utterances(document, 'test', reference, segments)

    def test_cli_distinguishes_uninterrupted_from_resume(self):
        base = Path.home() / 'dev/agents/scratch/amico-play/benchmark-v18'
        base.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=base) as scratch:
            audio, reference, export = [Path(scratch) / name for name in ('fixture.wav', 'reference.txt', 'export.json')]
            prepare.save_pcm(audio, bytes(32000))
            reference.write_text('Ciao', encoding='utf-8')
            attempts = [dict(fromWindow=0, status='complete', wallSeconds=3, firstTextSeconds=2,
                             health=dict(peakRssBytes=42, initialBattery=dict(plugged=0)))]
            data = dict(audioSha256=prepare.digest(audio), complete=True, windows=[dict(ordinal=0, ownedStart=0,
                        ownedEnd=1, language='it', segmentIds=[0])], segments=[dict(id=0, start=0, end=1, text='Ciao')],
                        attempts=attempts, model=dict(id='fixture'), runRevision='test', platform={}, duration=1)
            prepare.dump(export, data)
            command = [sys.executable, str(HERE / 'score-run.py'), str(audio), str(reference), str(export),
                       '--require-uninterrupted']
            result = json.loads(subprocess.check_output(command))
            self.assertEqual(result['first_text_seconds'], 2)
            self.assertEqual(result['window_languages'][0]['language'], 'it')
            self.assertEqual(result['wer'], 0)
            data['attempts'] = [dict(fromWindow=0, status='paused'), *attempts]
            prepare.dump(export, data)
            rejected = subprocess.run(command, capture_output=True, text=True, check=False)
            self.assertNotEqual(rejected.returncode, 0)
            self.assertIn('one uninterrupted complete attempt', rejected.stderr)


if __name__ == '__main__':
    unittest.main()
