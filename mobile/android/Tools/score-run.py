#!/usr/bin/env python3
"""Score an Android Phase 0 export locally. Output can contain transcript excerpts."""
import argparse
import hashlib
import json
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'ios/Tools'))
from score_transcript import inspect_cues, score, words


def read_json(path):
    return json.loads(path.read_text(encoding='utf-8'))


def timed_text(segments, start, end):
    selected = []
    for segment in segments:
        if segment.get('words'):
            selected.extend(w['word'] for w in segment['words'] if start <= (w['start'] + w['end']) / 2 < end)
        elif start <= (segment['start'] + segment['end']) / 2 < end:
            selected.append(segment['text'])
    return ' '.join(selected)


def repetition_candidates(segments, windows):
    """Flag candidates, not errors: genuine repetition and coincident token times are possible."""
    tokens = []
    for segment in segments:
        for item in segment.get('words') or [dict(segment, word=segment['text'])]:
            tokens.extend((w, item['start'], item['end'], bool(segment.get('words'))) for w in words(item['word']))
    seams = [w['ownedEnd'] for w in windows[:-1]]
    return [dict(seam=seam, word=a[0], left=[a[1], a[2]], right=[b[1], b[2]], word_timed=a[3] and b[3])
            for seam in seams for a, b in zip(tokens, tokens[1:])
            if a[0] == b[0] and a[1] < seam + 2 and b[2] > seam - 2
            and abs((a[1] + a[2]) / 2 - seam) <= 2 and abs((b[1] + b[2]) / 2 - seam) <= 2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('audio', type=Path)
    parser.add_argument('reference', type=Path)
    parser.add_argument('export', type=Path)
    parser.add_argument('--manifest', type=Path, help='Shared iOS synthetic manifest with seam cues')
    parser.add_argument('--utterances', type=Path, help='JSON object with utterances [{start,end,text,language}], e.g. VoxPopuli sidecar')
    parser.add_argument('--partial', action='store_true', help='Permit an incomplete run, for recovery inspection, not model ranking')
    parser.add_argument('--before-resume', type=Path, help='Partial same-run Include text export taken after the stop')
    parser.add_argument('--baseline', type=Path, help='Uninterrupted Include text export of the same model revision and audio')
    args = parser.parse_args()
    run = read_json(args.export)
    with args.audio.open('rb') as stream:
        sha = hashlib.file_digest(stream, 'sha256').hexdigest()
    if run['audioSha256'] != sha:
        parser.error('audio SHA-256 differs from export')
    if not run['complete'] and not args.partial:
        parser.error('incomplete run (use --partial for recovery checks)')
    if 'segments' not in run:
        parser.error('metrics-only export; use Include text for local scoring')
    windows, segments = run['windows'], run['segments']
    if [w['ordinal'] for w in windows] != list(range(len(windows))) or [s['id'] for s in segments] != list(range(len(segments))):
        parser.error('checkpoint ordinals or segment IDs are not contiguous')
    if [sid for w in windows for sid in w['segmentIds']] != [s['id'] for s in segments]:
        parser.error('checkpoint segment IDs do not match transcript')
    attempts = run['attempts']
    uninterrupted = run['complete'] and len(attempts) == 1 and attempts[0]['status'] == 'complete' and attempts[0]['fromWindow'] == 0
    health = attempts[-1].get('health', {}) if attempts else {}
    result = dict(
        audio_sha256=sha, model=run['model']['id'], revision=run['runRevision'], complete=run['complete'],
        uninterrupted=uninterrupted, platform=run['platform'], windows=len(windows),
        wall_seconds=attempts[0]['wallSeconds'] if uninterrupted else None,
        wall_rtf=attempts[0]['wallSeconds'] / run['duration'] if uninterrupted else None,
        last_attempt_peak_rss_bytes=health.get('peakRssBytes'), last_attempt_thermal_highest=health.get('thermalHighest'),
        **score(args.reference.read_text(encoding='utf-8'), ' '.join(s['text'] for s in segments)),
        seam_repetition_review=repetition_candidates(segments, windows),
    )
    for path, is_prefix in ((args.before_resume, True), (args.baseline, False)):
        if not path:
            continue
        other = read_json(path)
        if other.get('audioSha256') != sha or other.get('runRevision') != run['runRevision'] or 'segments' not in other:
            parser.error('comparison requires same audio, revision and Include text exports')
        if is_prefix:
            if other['runId'] != run['runId'] or not attempts:
                parser.error('before-resume export is not from this run')
            previous_cursor = len(other['windows'])
            result['recovery'] = dict(
                saved_windows=previous_cursor, resumed_from=attempts[-1]['fromWindow'],
                resumed_at_checkpoint=attempts[-1]['fromWindow'] == previous_cursor,
                identical_committed_prefix=other['segments'] == segments[:len(other['segments'])],
            )
        else:
            result['baseline_comparison'] = dict(
                identical_segments=other['segments'] == segments,
                **score(' '.join(s['text'] for s in other['segments']), ' '.join(s['text'] for s in segments)),
            )
    if args.manifest:
        fixture = next((f for f in read_json(args.manifest) if f['reference'] == args.reference.name), None)
        if not fixture or fixture['sha256'] != sha:
            parser.error('no matching audio/reference in synthetic manifest')
        result['boundary_cues'] = inspect_cues(segments, fixture)
    if args.utterances:
        utterances = read_json(args.utterances)
        if utterances.get('sha256', sha) != sha:
            parser.error('utterance reference SHA-256 differs from audio')
        result['utterances'] = []
        totals = {}
        for cue in utterances['utterances']:
            heard = timed_text(segments, cue['start'], cue['end'])
            metrics = score(cue['text'], heard)
            result['utterances'].append(dict(cue, heard=heard, no_recognized_words=not words(heard), **metrics))
            lang = totals.setdefault(cue['language'], [0, 0])
            lang[0] += metrics['reference_words']
            lang[1] += metrics['word_edits']
        result['timed_utterance_wer_by_language'] = {k: (v[1] / v[0] if v[0] else None) for k, v in totals.items()}
    print(json.dumps(result, indent=2, ensure_ascii=False))


if __name__ == '__main__':
    main()
