#!/usr/bin/env python3
"""Score desktop or mobile transcript JSON locally against a UTF-8 reference."""

import argparse
import json
from pathlib import Path
import re
import unicodedata


def words(text):
    # Retain Italian diacritics and internal apostrophes, but normalize curly
    # apostrophes, case, punctuation and whitespace identically on both sides.
    normalized = unicodedata.normalize("NFC", text).casefold().replace("’", "'")
    return re.findall(r"[^\W_]+(?:'[^\W_]+)*", normalized, re.UNICODE)


def distance(reference, hypothesis):
    """Levenshtein word edit distance using one row of memory."""
    if len(hypothesis) > len(reference):
        reference, hypothesis = hypothesis, reference
    previous = list(range(len(hypothesis) + 1))
    for i, expected in enumerate(reference, 1):
        current = [i]
        for j, actual in enumerate(hypothesis, 1):
            current.append(min(current[-1] + 1, previous[j] + 1, previous[j - 1] + (actual != expected)))
        previous = current
    return previous[-1]


def score(reference, hypothesis):
    ref, hyp = words(reference), words(hypothesis)
    edits = distance(ref, hyp)
    return {"reference_words": len(ref), "hypothesis_words": len(hyp), "word_edits": edits,
            "wer": edits / len(ref) if ref else None}


def inspect_cues(segments, fixture):
    results = []
    for cue in fixture["boundary_cues"]:
        start = cue["cue_start_seconds"]
        candidates = []
        for segment in segments:
            if segment["end"] <= start - 0.4 or segment["start"] >= start + 5.5:
                continue
            if segment.get("words"):
                candidates.extend(word["word"].strip() for word in segment["words"]
                                  if start - 0.4 <= (word["start"] + word["end"]) / 2 < start + 5.5)
            else:
                candidates.append(segment["text"])
        caption = " ".join(candidates)
        expected = words(cue["text"])
        actual = words(caption)
        occurrences = sum(actual[i:i + len(expected)] == expected for i in range(len(actual)))
        results.append({**cue, "heard_near_boundary": caption, "exact_occurrences": occurrences})
    return results


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("transcript", type=Path)
    parser.add_argument("--manifest", type=Path, help="Also inspect timestamped synthetic seam cues")
    args = parser.parse_args()
    reference = args.reference.read_text(encoding="utf-8")
    document = json.loads(args.transcript.read_text(encoding="utf-8"))
    segments = document["segments"]
    output = score(reference, " ".join(segment["text"] for segment in segments))
    if args.manifest:
        fixtures = json.loads(args.manifest.read_text(encoding="utf-8"))
        fixture = next((f for f in fixtures if f["reference"] == args.reference.name), None)
        if fixture is None:
            parser.error(f"Reference {args.reference.name} is not in the manifest")
        output["boundary_cues"] = inspect_cues(segments, fixture)
    print(json.dumps(output, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
