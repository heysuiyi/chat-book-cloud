"""Score saved chapter fact proposal API responses against author-labelled Markdown."""

import argparse
from collections import Counter
from dataclasses import dataclass
from decimal import Decimal
from hashlib import sha256
import json
from pathlib import Path
import re

DECIMAL = re.compile(r"[+−-]?[0-9]+(?:\.[0-9]+)?")
KEY_FIELDS = ("factId", "scope", "unit")
USAGE_FIELDS = ("tokenInput", "tokenOutput", "latencyMs")
RULE = "numeric-fact-eval-v1"


@dataclass(frozen=True)
class Observation:
    key: tuple[str, str, str]
    value: Decimal
    start: int
    end: int

    def covers(self, expected):
        return (self.key == expected.key and self.value == expected.value
                and self.start <= expected.start and expected.end <= self.end)


def array(value, label):
    if not isinstance(value, list):
        raise ValueError(f"{label} must be an array")
    return value


def field(obj, name):
    value = obj.get(name)
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"{name} must be a non-empty string")
    return value


def positive(value, label):
    if type(value) is not int or value <= 0:
        raise ValueError(f"{label} must be a positive integer")
    return value


def fact_key(item):
    return tuple(field(item, name) for name in KEY_FIELDS)


def observation(item, markdown, encoded, *, gold=False):
    value = field(item, "value")
    if len(value) > 64 or DECIMAL.fullmatch(value) is None:
        raise ValueError("value must be a decimal string")
    quote = field(item, "quote")
    quote_bytes = quote.encode("utf-16-le")
    start, end = item.get("startOffset"), item.get("endOffset")
    if gold and start is None and end is None:
        position = markdown.find(quote)
        if position == -1 or markdown.find(quote, position + 1) != -1:
            raise ValueError("gold quote requires a unique occurrence or explicit offsets")
        start = len(markdown[:position].encode("utf-16-le")) // 2
        end = start + len(quote_bytes) // 2

    if (type(start) is not int or type(end) is not int
            or not 0 <= start < end <= len(encoded) // 2
            or encoded[start * 2:end * 2] != quote_bytes):
        raise ValueError("UTF-16 offsets do not match the quote")
    return Observation(fact_key(item), Decimal(value.replace("−", "-")), start, end)


def match_proposals(proposals, expected):
    """Find one-to-one matches when multiple expanded quotes cover the same label."""
    eligible = {index: [label for label, target in enumerate(expected) if proposal.covers(target)]
                for index, proposal in proposals.items()}
    matched = {}

    def assign(proposal, visited):
        for label in eligible[proposal]:
            if label in visited:
                continue
            visited.add(label)
            if label not in matched or assign(matched[label], visited):
                matched[label] = proposal
                return True
        return False

    for proposal in eligible:
        assign(proposal, set())
    return matched


def read_usage(data):
    usage = data.get("usage")
    if usage is None:
        return {"model": None, **dict.fromkeys(USAGE_FIELDS)}
    if not isinstance(usage, dict):
        raise ValueError("usage must be an object or null")
    model = usage.get("model")
    if model is not None and not isinstance(model, str):
        raise ValueError("usage.model must be a string or null")
    result = {"model": model}
    for key in USAGE_FIELDS:
        amount = usage.get(key)
        if amount is not None and (type(amount) is not int or amount < 0):
            raise ValueError(f"usage.{key} must be a non-negative integer or null")
        result[key] = amount
    return result


def score_case(case, response, catalogue):
    markdown = case["markdown"]
    if not isinstance(markdown, str):
        raise ValueError("markdown must be a string")
    encoded = markdown.encode("utf-16-le")
    expected = [observation(item, markdown, encoded, gold=True)
                for item in array(case.get("expected"), "expected")]
    if len(set(expected)) != len(expected) or any(item.key not in catalogue for item in expected):
        raise ValueError("expected observations must be unique and use catalogue keys")

    if not isinstance(response, dict) or response.get("code") != 200 or not isinstance(response.get("data"), dict):
        raise ValueError("a successful API response envelope is required")
    data = response["data"]
    draft = positive(data.get("draftId"), "draftId")
    version = positive(data.get("versionNo"), "versionNo")
    proposals = {}
    invalid = {}
    for index, item in enumerate(array(data.get("proposals"), "proposals")):
        try:
            if not isinstance(item, dict) or positive(item.get("versionNo"), "proposal versionNo") != version:
                raise ValueError("proposal version does not match response")
            proposals[index] = observation(item, markdown, encoded)
        except ValueError as error:
            invalid[index] = str(error)

    matched = match_proposals(proposals, expected)
    used = set(matched.values())
    false_positives = [
        {"proposal": index, "reason": invalid.get(index, "no unmatched gold observation")}
        for index in sorted((proposals.keys() - used) | invalid.keys())
    ]
    rejected = Counter(field(item, "reason") for item in array(data.get("rejected"), "rejected"))
    return {
        "id": case["id"],
        "draftId": draft,
        "versionNo": version,
        "ruleVersion": field(data, "ruleVersion"),
        "matches": [{"expected": label, "proposal": matched[label]} for label in sorted(matched)],
        "falsePositives": false_positives,
        "falseNegatives": sorted(set(range(len(expected))) - matched.keys()),
        "serverRejections": dict(rejected),
        "usage": read_usage(data),
    }


def evaluate(fixture, responses):
    catalogue = set(map(fact_key, array(fixture.get("catalogue"), "catalogue")))
    cases = array(fixture.get("cases"), "cases")
    ids = [field(case, "id") for case in cases]
    if not ids or len(set(ids)) != len(ids):
        raise ValueError("fixture must have nonempty, unique case IDs")
    if not isinstance(responses, dict) or set(ids) != responses.keys():
        raise ValueError("responses must contain exactly the fixture case IDs")

    results = []
    for case in cases:
        try:
            results.append(score_case(case, responses[case["id"]], catalogue))
        except (KeyError, TypeError, AttributeError, ValueError) as error:
            raise ValueError(f'{case["id"]}: {error}') from error
    tp = sum(len(case["matches"]) for case in results)
    fp = sum(len(case["falsePositives"]) for case in results)
    fn = sum(len(case["falseNegatives"]) for case in results)
    usage = {}
    for name in USAGE_FIELDS:
        reported = [case["usage"][name] for case in results if case["usage"][name] is not None]
        usage[name] = {"sumReported": sum(reported) if reported else None, "casesReported": len(reported)}

    return {
        "evaluationRule": RULE,
        "summary": {
            "cases": len(results),
            "truePositive": tp,
            "falsePositive": fp,
            "falseNegative": fn,
            "precision": tp / (tp + fp) if tp + fp else None,
            "recall": tp / (tp + fn) if tp + fn else None,
            "usage": usage,
        },
        "cases": results,
    }


def unique_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError(f"duplicate JSON key: {key}")
        result[key] = value
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixture", type=Path, help="author-labelled JSON fixture")
    parser.add_argument("responses", type=Path, help="JSON object of full API responses keyed by case ID")
    args = parser.parse_args()
    try:
        fixture, responses = args.fixture.read_bytes(), args.responses.read_bytes()
        result = evaluate(json.loads(fixture, object_pairs_hook=unique_object),
                          json.loads(responses, object_pairs_hook=unique_object))
    except (OSError, ValueError, TypeError, AttributeError) as error:
        parser.exit(2, f"{parser.prog}: {error}\n")
    result["inputs"] = {"fixtureSha256": sha256(fixture).hexdigest(), "responsesSha256": sha256(responses).hexdigest()}
    print(json.dumps(result, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
