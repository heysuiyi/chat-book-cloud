from copy import deepcopy
import json
from pathlib import Path
import subprocess
import sys
import unittest

from evaluate_numeric_facts import evaluate, match_proposals, Observation
from decimal import Decimal

HERE = Path(__file__).resolve().parent
RESOURCES = HERE.parent / "src/test/resources/writing"
FIXTURE = RESOURCES / "chapter-numeric-facts.json"
RESPONSES = RESOURCES / "chapter-numeric-facts-synthetic-responses.json"


class EvaluationTest(unittest.TestCase):
    def setUp(self):
        self.fixture = json.loads(FIXTURE.read_text(encoding="utf-8"))
        self.responses = json.loads(RESPONSES.read_text(encoding="utf-8"))

    def test_scores_semantic_error_and_duplicate_as_false_positives(self):
        result = evaluate(self.fixture, self.responses)
        summary = result["summary"]
        self.assertEqual((2, 2, 1), (summary["truePositive"], summary["falsePositive"], summary["falseNegative"]))
        self.assertEqual(0.5, summary["precision"])
        self.assertAlmostEqual(2 / 3, summary["recall"])
        experiment, _, conflict, outside = result["cases"]
        self.assertEqual([{"expected": 0, "proposal": 0}], experiment["matches"])
        self.assertEqual([1], [item["proposal"] for item in experiment["falsePositives"]])
        self.assertEqual([0], conflict["falseNegatives"])
        self.assertEqual({"VALUE_NOT_IN_QUOTE": 1}, conflict["serverRejections"])
        self.assertEqual([{"proposal": 0, "reason": "no unmatched gold observation"}], outside["falsePositives"])
        self.assertEqual({"sumReported": 66, "casesReported": 3}, summary["usage"]["tokenOutput"])

    def test_reassigns_an_expanded_match_to_avoid_counting_a_false_negative(self):
        key = ("latency", "fixed", "ms")
        expected = [Observation(key, Decimal("40"), 3, 12), Observation(key, Decimal("40.00"), 17, 28)]
        proposals = {0: Observation(key, Decimal("40.0"), 0, 34), 1: Observation(key, Decimal("40"), 3, 12)}
        self.assertEqual({0: 1, 1: 0}, match_proposals(proposals, expected))

    def test_ignores_wrong_utf16_offsets_and_wrong_versions_when_matching(self):
        proposals = self.responses["experiment"]["data"]["proposals"]
        proposals[0]["startOffset"] -= 1
        proposals[1]["versionNo"] += 1
        result = evaluate(self.fixture, self.responses)["cases"][0]
        self.assertEqual([0], result["falseNegatives"])
        self.assertEqual(["UTF-16 offsets do not match the quote", "proposal version does not match response"],
                         [item["reason"] for item in result["falsePositives"]])

    def test_rejects_missing_cases_and_failed_api_responses(self):
        missing = deepcopy(self.responses)
        del missing["outside-scope"]
        with self.assertRaisesRegex(ValueError, "exactly the fixture case IDs"):
            evaluate(self.fixture, missing)
        self.responses["experiment"] = {"code": 400, "msg": "版本已变化"}
        with self.assertRaisesRegex(ValueError, "experiment: a successful API response"):
            evaluate(self.fixture, self.responses)

    def test_cli_replays_deterministically_with_file_hashes(self):
        command = [sys.executable, str(HERE / "evaluate_numeric_facts.py"), str(FIXTURE), str(RESPONSES)]
        first = subprocess.check_output(command)
        self.assertEqual(first, subprocess.check_output(command))
        self.assertRegex(json.loads(first)["inputs"]["fixtureSha256"], r"^[0-9a-f]{64}$")


if __name__ == "__main__":
    unittest.main()
