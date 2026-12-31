#!/usr/bin/env python3
"""Fail only when a measure falls below the best this repository has recorded.

The coverage gate is a ratchet: the repository holds the best number it has
already recorded, and the bar only rises. It is not a threshold somebody
picked.

Irvan, 31 December 2026: "with the incomplete coverage making failures too
noisy, i am beginning to think we should rachet them", then "yeah yeah let's
rachet them and let's see how many red we will still have". That reverses the
27 December rule that the gate goes on at 100 and stays red until it is
covered. It also supersedes any note in this repository that recorded a 100 gate as
the rule; the later instruction stands.
100 stays a goal on the coverage page and in the roadmap, not a failing gate.

The figures come from the repository's own gate, not from the raw report: the
gate prints them with --totals-json in exactly the scope it judges, and this
reads that, so the floor and the recorded point cannot come from two different
scopes. A totals file that does not carry every measure the history has is exit
2 rather than a quiet partial comparison.

Exit codes: 0 every measure at or above its floor, 1 a measure fell below it,
2 no usable figures or a partial read.
"""

import argparse
import json
import sys

MEASURES = ("statements", "branches", "functions", "lines")


def load_totals(path):
    with open(path, encoding="utf-8") as handle:
        document = json.load(handle)
    return {m: float(document[m]) for m in MEASURES if isinstance(document.get(m), (int, float))}


def floors(history, slice_name):
    """The best each measure has ever recorded for this slice."""
    with open(history, encoding="utf-8") as handle:
        document = json.load(handle)
    best = {}
    for point in document.get("points", []):
        slices = point.get("slices") or []
        matching = [e for e in slices if e.get("slice") == slice_name]
        candidates = matching if matching else ([point] if not slices else [])
        # Only a point measured in this scope can set a floor: before 1 January 2027 the
        # history was recorded from the report-level counters, which is a different
        # measurement of the same report.
        candidates = [c for c in candidates if c.get("scope") == "coverage-gate"]
        for entry in candidates:
            for measure in MEASURES:
                value = entry.get(measure)
                if isinstance(value, (int, float)) and (measure not in best or value > best[measure]):
                    best[measure] = float(value)
    return best


def main(argv=None):
    ap = argparse.ArgumentParser(description="fail only below the best this repository recorded")
    ap.add_argument("--totals", required=True, help="the gate's --totals-json output")
    ap.add_argument("--history", default="coverage-history.json")
    ap.add_argument("--slice", default=None, help="the slice these figures belong to")
    args = ap.parse_args(argv)

    try:
        current = load_totals(args.totals)
    except (OSError, ValueError) as exc:
        print("coverage ratchet: no usable figures (%s)" % exc, file=sys.stderr)
        return 2
    if not current:
        print("coverage ratchet: the totals carried no measure", file=sys.stderr)
        return 2

    slice_name = args.slice or "total"
    try:
        best = floors(args.history, slice_name)
    except (OSError, ValueError) as exc:
        print("coverage ratchet: no readable history (%s), so nothing can be held" % exc,
              file=sys.stderr)
        return 2

    missing = [m for m in best if m not in current]
    if missing:
        print("coverage ratchet: the figures carry no %s, which the history records for %s - a "
              "partial read is not a comparison" % (", ".join(sorted(missing)), slice_name),
              file=sys.stderr)
        return 2

    if not best:
        print("coverage ratchet: %s has no floor recorded yet, so this run recorded a baseline "
              "and did not compare: %s" % (slice_name, ", ".join(
                  "%s %.2f%%" % (m, current[m]) for m in MEASURES if m in current)))
        return 0

    print("coverage ratchet: %s, held to the best this slice has recorded" % slice_name)
    short = []
    for measure in MEASURES:
        if measure not in current:
            continue
        floor = best[measure]
        # Compared at the precision the page records and prints: two decimals. The figure is a
        # full-precision float and the floor comes from the history; a difference in the third
        # decimal printed as a tie and still failed, so a line could say BELOW while showing the
        # same figure as its floor. A drop the page can show still fails (main, 1 January 2027).
        shown = round(current[measure], 2)
        floor_shown = round(floor, 2)
        ok = shown >= floor_shown
        print("  %-11s %6.2f%%   floor %6.2f%%   %s"
              % (measure, shown, floor_shown, "at or above" if ok else "BELOW"))
        if not ok:
            short.append(measure)
    print()
    if short:
        print("coverage ratchet: FAILED - %d of %d measures fell below the best this repository "
              "has recorded" % (len(short), len(current)))
        return 1
    print("coverage ratchet: every measure is at or above its floor")
    return 0


if __name__ == "__main__":
    sys.exit(main())
