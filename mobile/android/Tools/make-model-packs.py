#!/usr/bin/env python3
"""Fetch only pinned public model weights; create SAF-installable packs. No app data read."""
import argparse
import hashlib
import json
from pathlib import Path
import subprocess
import zipfile

CATALOG = Path(__file__).resolve().parents[1] / 'app/src/main/assets/models.json'


def verify(path, entry):
    if not path.is_file() or path.stat().st_size != entry['bytes']:
        return False
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            digest.update(chunk)
    return digest.hexdigest() == entry['sha256']


def main():
    models = {m['id']: m for m in json.loads(CATALOG.read_text())}
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('output', type=Path)
    parser.add_argument('models', choices=models, nargs='+')
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    for key in args.models:
        model = models[key]
        cache = args.output / 'weights' / key
        cache.mkdir(parents=True, exist_ok=True)
        pack = args.output / (key + '.zip')
        temp = pack.with_suffix('.partial')
        with zipfile.ZipFile(temp, 'w', compression=zipfile.ZIP_STORED) as archive:
            for entry in model['files']:
                path = cache / entry['name']
                path.parent.mkdir(parents=True, exist_ok=True)
                if not verify(path, entry):
                    pending = path.with_suffix(path.suffix + '.partial')
                    repo = entry.get('repo', model['repo'])
                    revision = entry.get('revision', model['revision'])
                    url = f"https://huggingface.co/{repo}/resolve/{revision}/{entry['name']}"
                    subprocess.run(['curl', '--fail', '--location', '--retry', '3', url, '-o', pending], check=True)
                    if not verify(pending, entry):
                        raise ValueError(f'Artifact does not match pin: {entry["name"]}')
                    pending.replace(path)
                archive.write(path, entry['name'])
        temp.replace(pack)
        print(pack, flush=True)


if __name__ == '__main__':
    main()
