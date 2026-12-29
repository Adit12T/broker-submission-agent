#!/usr/bin/env python3
"""List what is missing from an extracted submission. Standard library only."""
import json
import sys
from datetime import date
from pathlib import Path

CHECKLIST = json.loads((Path(__file__).parent.parent / "references" / "checklist.json").read_text())


def check(result: dict) -> dict:
    fields = {k: v for k, v in (result.get("fields") or {}).items() if v not in (None, "")}
    lines = set(fields.get("lines_requested") or [])
    # When the lines are unknown, only the fields that every submission needs are checked.
    missing = [f["name"] for f in CHECKLIST["fields"]
               if ("ALL" in f["lines"] or lines & set(f["lines"])) and f["name"] not in fields]
    problems, rule = [], CHECKLIST["loss_history"]
    try:
        effective = date.fromisoformat(str(fields["effective_date"]))
    except (KeyError, ValueError):
        effective = None
    if effective:
        needed = {effective.year - n for n in range(1, rule["years_required"] + 1)}
        absent = sorted(needed - set(result.get("loss_years") or []))
        if absent:
            problems.append({"code": "LOSS_YEARS_MISSING", "years": absent})
        valued = result.get("loss_valued")
        if valued and (effective - date.fromisoformat(valued)).days > rule["max_valuation_age_days"]:
            problems.append({"code": "LOSS_RUN_OLD", "valued": valued})
    return {"missing": missing, "loss_problems": problems}


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("usage: check_submission.py result.json")
    print(json.dumps(check(json.loads(Path(sys.argv[1]).read_text())), indent=2))
