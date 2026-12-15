#!/usr/bin/env python3
"""Change only the length/container of the generated 16-second bilingual note."""

import argparse
from pathlib import Path
import subprocess
import wave

RATE = 16_000
BYTES_PER_SECOND = RATE * 2


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("note", type=Path, help="note.m4a produced by benchmark_audio.py; note.txt must be next to it")
    parser.add_argument("output", type=Path, help="New folder for the probe WAVs and references")
    args = parser.parse_args()
    reference = args.note.with_suffix(".txt").read_text(encoding="utf-8")
    phrases = [line for line in reference.splitlines() if line.strip()]
    if len(phrases) != 2:
        parser.error("The reference should contain the original note's two sentences")
    pcm = subprocess.run(["ffmpeg", "-v", "error", "-i", str(args.note), "-ac", "1", "-ar", str(RATE),
                          "-f", "s16le", "pipe:1"], capture_output=True, check=True).stdout
    if len(pcm) != 16 * BYTES_PER_SECOND:
        parser.error("Expected the original 16-second fixture at 16 kHz after decoding")
    args.output.mkdir(parents=True, exist_ok=False)
    variants = [
        ("note-same-pcm", pcm, reference),
        ("note-en-only", pcm[:int(6.5 * BYTES_PER_SECOND)], phrases[0] + "\n"),
        ("note-trim-tail", pcm[:12 * BYTES_PER_SECOND], reference),
        ("note-pad-tail", pcm + bytes(12 * BYTES_PER_SECOND), reference),
    ]
    for name, audio, text in variants:
        with wave.open(str(args.output / f"{name}.wav"), "wb") as writer:
            writer.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
            writer.writeframes(audio)
        (args.output / f"{name}.txt").write_text(text, encoding="utf-8")
    print(f"Generated {len(variants)} note probes in {args.output}")


if __name__ == "__main__":
    main()
