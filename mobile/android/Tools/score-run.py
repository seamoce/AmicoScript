#!/usr/bin/env python3
"""Score an Android Phase 0 export locally. Output can contain transcript excerpts."""
import argparse
import hashlib
import json
import math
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


def score_utterances(document, sha, reference, segments):
    if document.get('sha256') != sha:
        raise ValueError('utterance reference SHA-256 missing or different from audio')
    rows = document['utterances']
    if words(' '.join(row['text'] for row in rows)) != words(reference):
        raise ValueError('utterance texts do not match the whole reference in order')
    scored, totals, previous_end = [], {}, 0
    for cue in rows:
        start, end = cue['start'], cue['end']
        if not (math.isfinite(start) and math.isfinite(end) and previous_end <= start < end):
            raise ValueError('utterances must be finite, ordered, positive and non-overlapping')
        if not cue['language'].strip() or not words(cue['text']):
            raise ValueError('each utterance needs a language and reference words')
        previous_end = end
        heard = timed_text(segments, start, end)
        metrics = score(cue['text'], heard)
        scored.append(dict(cue, heard=heard, no_recognized_words=not words(heard), **metrics))
        lang = totals.setdefault(cue['language'], dict(reference_words=0, word_edits=0, empty_utterances=0, utterances=0))
        lang['reference_words'] += metrics['reference_words']
        lang['word_edits'] += metrics['word_edits']
        lang['empty_utterances'] += not words(heard)
        lang['utterances'] += 1
    for lang in totals.values():
        lang['wer'] = lang['word_edits'] / lang['reference_words']
    return scored, totals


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
    parser.add_argument('--require-uninterrupted', action='store_true', help='Reject completed runs with more than one attempt')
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
    if args.require_uninterrupted and not uninterrupted:
        parser.error('comparison requires one uninterrupted complete attempt starting at window zero')
    last = attempts[-1] if attempts else {}
    health = last.get('health', {})
    reference = args.reference.read_text(encoding='utf-8')
    result = dict(
        audio_sha256=sha, model=run['model']['id'], revision=run['runRevision'], complete=run['complete'],
        uninterrupted=uninterrupted, platform=run['platform'], windows=len(windows),
        window_languages=[{k: w.get(k) for k in ('ordinal', 'ownedStart', 'ownedEnd', 'language')} for w in windows],
        duration_seconds=run['duration'],
        wall_seconds=last['wallSeconds'] if uninterrupted else None,
        wall_rtf=last['wallSeconds'] / run['duration'] if uninterrupted else None,
        first_text_seconds=last.get('firstTextSeconds') if uninterrupted else None,
        first_commit_seconds=last.get('firstCommitSeconds') if uninterrupted else None,
        last_attempt_status=last.get('status'),
        last_attempt_peak_rss_bytes=health.get('peakRssBytes'), last_attempt_thermal_highest=health.get('thermalHighest'),
        last_attempt_initial_battery=health.get('initialBattery'), last_attempt_final_battery=health.get('finalBattery'),
        **score(reference, ' '.join(s['text'] for s in segments)),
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
        try:
            scored, totals = score_utterances(read_json(args.utterances), sha, reference, segments)
        except (ValueError, KeyError, TypeError) as error:
            parser.error(f'invalid --utterances: {error}')
        result['utterances'] = scored
        result['timed_utterance_totals_by_language'] = totals
        result['timed_utterance_wer_by_language'] = {k: v['wer'] for k, v in totals.items()}
    print(json.dumps(result, indent=2, ensure_ascii=False))


if __name__ == '__main__':
    main()
