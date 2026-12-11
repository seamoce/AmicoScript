import sys

import pytest

from api.routes import releases


@pytest.mark.parametrize(
    ("module", "version_file", "frozen"),
    [
        ("backend/api/routes/releases.py", "VERSION", False),
        ("amicoscript/backend/api/routes/releases.py", "amicoscript/backend/VERSION", False),
        ("api/routes/releases.py", "VERSION", True),
    ],
)
def test_version_from_distribution(tmp_path, monkeypatch, module, version_file, frozen):
    monkeypatch.setattr(releases, "__file__", str(tmp_path / module))
    monkeypatch.delattr(sys, "_MEIPASS", raising=False)
    if frozen:
        monkeypatch.setattr(sys, "_MEIPASS", str(tmp_path), raising=False)
    path = tmp_path / version_file
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text("1.20.1\n", encoding="utf-8")

    assert releases.get_version() == {"version": "1.20.1"}
