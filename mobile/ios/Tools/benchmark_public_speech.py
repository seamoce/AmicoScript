#!/usr/bin/env python3
"""Assemble a bilingual test from attributed, real VoxPopuli speakers (not a single conversation)."""

import argparse
import hashlib
import io
import json
from pathlib import Path
import subprocess
import urllib.request
import wave

REPO = "facebook/voxpopuli"
REVISION = "42f01879c780b4a2e90ec0b4f616c2ece526e4f1"
RATE = 16_000


class HTTPRangeFile(io.RawIOBase):
    """Parquet can read selected row groups without fetching both complete dataset shards."""

    def __init__(self, url):
        self.url = url
        self.position = 0
        with urllib.request.urlopen(urllib.request.Request(url, headers={"Range": "bytes=0-3"}), timeout=45) as response:
            if response.status != 206:
                raise OSError("VoxPopuli download server did not honor the byte range")
            self.size = int(response.headers["Content-Range"].rsplit("/", 1)[1])

    def readable(self):
        return True

    def seekable(self):
        return True

    def tell(self):
        return self.position

    def seek(self, offset, whence=io.SEEK_SET):
        base = {io.SEEK_SET: 0, io.SEEK_CUR: self.position, io.SEEK_END: self.size}[whence]
        if base + offset < 0:
            raise ValueError("Invalid Parquet seek")
        self.position = base + offset
        return self.position

    def read(self, size=-1):
        start = self.position
        end = self.size if size < 0 else min(start + size, self.size)
        if start >= end:
            return b""
        # A distinct query key prevents a proxy from reusing a signed redirect for a different range.
        request = urllib.request.Request(f"{self.url}&range={start}-{end - 1}", headers={"Range": f"bytes={start}-{end - 1}"})
        with urllib.request.urlopen(request, timeout=90) as response:
            if response.status != 206 or not response.headers["Content-Range"].startswith(f"bytes {start}-{end - 1}/"):
                raise OSError("Unexpected range response from the audio dataset")
            data = response.read()
        if len(data) != end - start:
            raise OSError("Incomplete VoxPopuli byte range")
        self.position = end
        return data


def samples(language, count):
    import pyarrow.parquet as pq

    url = f"https://huggingface.co/datasets/{REPO}/resolve/{REVISION}/{language}/test-00000-of-00001.parquet?download=true"
    with HTTPRangeFile(url) as remote:
        parquet = pq.ParquetFile(remote)
        chosen = set()
        for batch in parquet.iter_batches(batch_size=12, columns=["audio", "audio_id", "raw_text", "speaker_id"], use_threads=False):
            for row in batch.to_pylist():
                speaker, text = row["speaker_id"], row["raw_text"].strip()
                if speaker in chosen or not text:
                    continue
                pcm = subprocess.run(
                    ["ffmpeg", "-v", "error", "-i", "pipe:0", "-ac", "1", "-ar", str(RATE), "-f", "s16le", "pipe:1"],
                    input=row["audio"]["bytes"], capture_output=True, check=True,
                ).stdout
                if not 3 * RATE <= len(pcm) // 2 <= 25 * RATE:
                    continue
                chosen.add(speaker)
                yield pcm, {"language": language, "source_id": row["audio_id"], "speaker_id": speaker, "text": text}
                if len(chosen) == count:
                    return
        raise ValueError(f"Not enough matching {language} samples")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("output", type=Path, help="New directory for real-speech probe files")
    parser.add_argument("--pairs", type=int, default=5, choices=range(1, 11))
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=False)
    rows = []
    path = args.output / "voxpopuli-en-it.wav"
    cursor = 0
    with wave.open(str(path), "wb") as writer:
        writer.setparams((1, 2, RATE, 0, "NONE", "not compressed"))
        for pair in zip(samples("en", args.pairs), samples("it", args.pairs), strict=True):
            for pcm, row in pair:
                end = cursor + len(pcm) // 2
                rows.append({**row, "start": cursor / RATE, "end": end / RATE})
                writer.writeframesraw(pcm)
                writer.writeframesraw(bytes(RATE))  # 0.5 s of silence between original utterances
                cursor = end + RATE // 2
    path.with_suffix(".txt").write_text("\n".join(row["text"] for row in rows) + "\n", encoding="utf-8")
    with path.open("rb") as audio:
        digest = hashlib.file_digest(audio, "sha256").hexdigest()
    manifest = {"dataset": REPO, "revision": REVISION, "split": "test", "sha256": digest,
                "seconds": cursor / RATE, "license_and_use": f"https://huggingface.co/datasets/{REPO}",
                "description": "Alternated excerpts from different public European Parliament speakers; not a natural code-switched conversation.",
                "utterances": rows}
    path.with_suffix(".json").write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Generated {path} ({cursor / RATE:.1f} s, {len(rows)} speakers)")


if __name__ == "__main__":
    main()
