import json
from pathlib import Path
import unittest

from backend.exports import render_export
from score_transcript import score


class BenchmarkToolsTests(unittest.TestCase):
    def test_mobile_fixture_uses_desktop_export_contract(self):
        fixture = Path(__file__).resolve().parents[1] / "Fixtures" / "desktop-transcript.json"
        transcript = json.loads(fixture.read_text(encoding="utf-8"))
        exported, _, _ = render_export("json", transcript)
        self.assertEqual(json.loads(exported), transcript)
        subtitles, _, _ = render_export("srt", transcript)
        self.assertIn("00:00:00,180 --> 00:00:00,910\n[SPEAKER_00] Ciao, perché?", subtitles.decode())
        self.assertIn("00:00:26,020 --> 00:00:26,670\nHello again.", subtitles.decode())

    def test_wer_keeps_diacritics_but_normalizes_case_and_punctuation(self):
        result = score("Ciao, perché? It's late.", "ciao perche IT’S very late!")
        self.assertEqual(result, {"reference_words": 4, "hypothesis_words": 5, "word_edits": 2, "wer": 0.5})


if __name__ == "__main__":
    unittest.main()
