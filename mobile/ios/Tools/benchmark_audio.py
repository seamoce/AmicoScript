#!/usr/bin/env python3
"""Generate synthetic English/Italian benchmark recordings locally using macOS voices."""

import argparse
import array
import hashlib
import json
from pathlib import Path
import random
import subprocess
import tempfile
import wave

RATE = 16_000
ENGLISH = (
    "Good morning. First, let's review which rooms are available for the workshop next Tuesday.",
    "I checked the larger room. It has a projector, but we'll need to bring our own extension cords.",
    "Could we schedule the second session immediately after lunch, while everyone is still in the building?",
    "The registration form should ask whether visitors need captions, step-free access, or a quiet space.",
    "I spoke with the caterer yesterday. Please count the vegetarian meals separately from the other orders.",
    "Before we publish the timetable, I'd like someone to check that no two demonstrations overlap.",
    "We should keep a few seats free near the front, in case the volunteer coordinator arrives late.",
    "Let's write down the decisions now. We can settle the smaller questions over coffee tomorrow.",
)
ITALIAN = (
    "Buongiorno a tutti. Prima di cominciare, controlliamo quali aule sono disponibili martedì prossimo.",
    "Ho verificato la sala più grande. C'è un proiettore, ma dobbiamo portare le nostre prolunghe.",
    "Possiamo programmare il secondo incontro subito dopo pranzo, quando sono tutti ancora qui?",
    "Nel modulo di iscrizione chiediamo se serve un ingresso accessibile oppure uno spazio tranquillo.",
    "Ieri ho parlato con chi prepara il pranzo. Contiamo a parte i pasti vegetariani e quelli senza glutine.",
    "Prima di pubblicare gli orari, controlliamo che le dimostrazioni non si svolgano nello stesso momento.",
    "Lasciamo qualche sedia libera vicino alla porta, nel caso in cui i volontari arrivino un po' tardi.",
    "Scriviamo subito le decisioni. Per le domande meno urgenti possiamo aspettare fino a domani.",
)
CUES = (
    "Please remember the blue notebook beside the window before the meeting ends.",
    "Ricordate il quaderno verde accanto alla finestra prima che finisca la riunione.",
)
NOTE = ("I left a voice note about tomorrow's meeting.", "Ho lasciato un messaggio per la riunione di domani.")


def voice(text, name, path):
    subprocess.run(["say", "-v", name, "-r", "165", "--data-format=LEI16@16000", "-o", str(path), text], check=True)
    with wave.open(str(path), "rb") as recorded:
        if (recorded.getnchannels(), recorded.getsampwidth(), recorded.getframerate()) != (1, 2, RATE):
            raise ValueError(f"Unexpected audio format: {recorded.getparams()}")
        return array.array("h", recorded.readframes(recorded.getnframes()))


def create_wav(path, duration, lines, *, noisy):
    rng = random.Random(142)
    cursor = 0
    cues = []
    reference = []
    with wave.open(str(path), "wb") as writer:
        writer.setparams((1, 2, RATE, 0, "NONE", "not compressed"))

        def write_gap(frames):
            while frames:
                count = min(frames, RATE)
                if noisy:
                    noise = array.array("h", rng.randbytes(2 * count))
                    writer.writeframesraw(array.array("h", (value >> 6 for value in noise)).tobytes())
                else:
                    writer.writeframesraw(bytes(count * 2))
                frames -= count

        for second, text, samples, boundary in lines:
            start = round(second * RATE)
            if start < cursor or start + len(samples) > duration * RATE:
                raise ValueError(f"Voice didn't fit slot at {second}s: {text}")
            write_gap(start - cursor)
            if noisy:
                noise = array.array("h", rng.randbytes(2 * len(samples)))
                samples = array.array("h", (max(-32768, min(32767, signal + (background >> 6)))
                                             for signal, background in zip(samples, noise, strict=True)))
            writer.writeframesraw(samples.tobytes())
            cursor = start + len(samples)
            reference.append(text)
            if boundary is not None:
                cues.append({"boundary_seconds": boundary, "cue_start_seconds": second, "text": text})
        write_gap(duration * RATE - cursor)
    path.with_suffix(".txt").write_text("\n".join(reference) + "\n", encoding="utf-8")
    return cues


def schedule(duration, rendered):
    for index, chunk in enumerate(range(0, duration, 26)):
        first = (index % 2, (index // 2) % len(ENGLISH))
        second = (1 - index % 2, (index * 3 + 2) % len(ENGLISH))
        for start, key in [(chunk + 6, first), (chunk + 15, second)]:
            text, samples = rendered[key]
            if start + len(samples) / RATE <= duration:
                yield start, text, samples, None
        boundary = chunk + 26
        if boundary + 6 < duration:
            text, samples = rendered[(index % 2, "cue")]
            yield boundary - 1.5, text, samples, boundary


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New output directory for audio, reference transcripts and manifest")
    parser.add_argument("--english", default="Samantha", help="Installed macOS English voice")
    parser.add_argument("--italian", default="Alice", help="Installed macOS Italian voice")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=False)
    scratch = Path.home() / "dev/agents/scratch/amicoscript-mobile"
    scratch.mkdir(parents=True, exist_ok=True)
    index = []
    with tempfile.TemporaryDirectory(dir=scratch) as work:
        rendered = {}
        for language, (texts, name) in enumerate(zip((ENGLISH, ITALIAN), (args.english, args.italian), strict=True)):
            for key, text in [*enumerate(texts), ("cue", CUES[language]), ("note", NOTE[language])]:
                rendered[(language, key)] = (text, voice(text, name, Path(work) / f"voice-{language}-{key}.wav"))
        note = Path(work) / "note.wav"
        create_wav(note, 16, [(0.5, *rendered[(0, "note")], None), (7.5, *rendered[(1, "note")], None)], noisy=False)
        m4a = args.output / "note.m4a"
        subprocess.run(["afconvert", "-f", "m4af", "-d", "aac", str(note), str(m4a)], check=True)
        m4a.with_suffix(".txt").write_bytes(note.with_suffix(".txt").read_bytes())
        index.append((m4a, 16, False, []))
        for name, duration in [("conversation-10m", 600), ("meeting-60m", 3600)]:
            path = args.output / f"{name}.wav"
            cues = create_wav(path, duration, schedule(duration, rendered), noisy=True)
            index.append((path, duration, True, cues))
    manifest = []
    for path, duration, noisy, cues in index:
        with path.open("rb") as audio:
            digest = hashlib.file_digest(audio, "sha256").hexdigest()
        manifest.append({"audio": path.name, "sha256": digest, "seconds": duration, "synthetic": True,
                         "english_voice": args.english, "italian_voice": args.italian, "noise": noisy,
                         "reference": path.with_suffix(".txt").name, "boundary_cues": cues})
    (args.output / "manifest.json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Generated {len(index)} benchmark clips in {args.output}")


if __name__ == "__main__":
    main()
