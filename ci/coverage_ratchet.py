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

The floor is the best each measure has ever recorded, and a run may sit inside the noise the
same tree has already shown: two points at one tree measured the same code, so the widest gap
between them is the measurement's own movement, not a regression. A measure with no same-tree
pair gets no tolerance. The floor never comes down.

Exit codes: 0 every measure at or above its floor, 1 a measure fell below it,
2 no usable figures or a partial read.
"""

import argparse
import json
import os
import sys

MEASURES = ("statements", "branches", "functions", "lines")


def load_totals(path):
    """(figures, scope): the measures, and the scope the gate measured them in."""
    with open(path, encoding="utf-8") as handle:
        document = json.load(handle)
    figures = {m: float(document[m]) for m in MEASURES if isinstance(document.get(m), (int, float))}
    # A totals file with no scope came from a gate older than the scope name. The points that gate
    # recorded were written under "coverage-gate", so that is the scope they belong to.
    return figures, document.get("scope") or "coverage-gate"


def slice_entries(document, slice_name):
    """Every entry of one slice, with the scope it was recorded in (None if it predates scopes)."""
    entries = []
    for point in document.get("points", []):
        slices = point.get("slices") or []
        matching = [entry for entry in slices if entry.get("slice") == slice_name]
        candidates = matching if matching else ([point] if not slices else [])
        for entry in candidates:
            entries.append((point, entry))
    return entries


def comparable(entries, scope):
    """(usable, skipped, other_scopes): the entries this run may be judged against, the ones that
    name too little to be compared at all, and the named scopes of the ones it may not.

    A point sets a floor only when it names the scope it was judged in and the source it measured.
    The scope names the measurement; the source names the code. A point missing either cannot be
    shown to be the same measurement of the same code, so it stays in the history as not comparable
    and sets no floor - the same rule the noise already follows, where a measure with no same-source
    pair is allowed nothing. That is not a refusal: refusing it would hand the repository a red for
    having a history, and using it would compare two measurements, which is what the guard exists to
    stop. The refusal is kept for two named scopes.
    """
    usable, skipped, others = [], [], set()
    for point, entry in entries:
        named = entry.get("scope") or point.get("scope")
        source = entry.get("source") or point.get("source")
        if named and named != scope:
            others.add(named)
        elif not named or not source:
            skipped.append((point, entry))
        else:
            usable.append((point, entry))
    return usable, skipped, others


def skipped_note(skipped, slice_name):
    """The lines that say which points were left out, and why. A skip that says nothing is the same
    fault as a comparison that says nothing."""
    if not skipped:
        return []
    lines = ["coverage ratchet: %d point(s) of %s name no scope or no source, so they are not "
             "comparable and set no floor:" % (len(skipped), slice_name)]
    for point, entry in skipped[-5:]:
        why = []
        if not (entry.get("scope") or point.get("scope")):
            why.append("no scope")
        if not (entry.get("source") or point.get("source")):
            why.append("no source")
        lines.append("  run %s %s: %s"
                     % (point.get("run_id"), (point.get("run_at") or "")[:10], " and ".join(why)))
    return lines


def entries_of(history, slice_name="total", scope="coverage-gate"):
    """The entries a floor or a noise figure may be read from, from a history file."""
    with open(history, encoding="utf-8") as handle:
        document = json.load(handle)
    usable, _skipped, _others = comparable(slice_entries(document, slice_name), scope)
    return usable


def floors(entries, slice_name=None):
    """The best each measure has ever recorded for this slice, in this run's scope."""
    if isinstance(entries, (str, os.PathLike)):
        entries = entries_of(entries, slice_name or "total")
    best = {}
    for _point, entry in entries:
        for measure in MEASURES:
            value = entry.get(measure)
            if isinstance(value, (int, float)) and (measure not in best or value > best[measure]):
                best[measure] = float(value)
    return best


def tolerance_sources(entries, slice_name=None):
    """Where each tolerance came from: the widest same-tree gap, and the two figures that made it.

    The number is not picked. Two points recorded at the same tree measured the same code, so
    whatever separates them is the measurement's own noise, and the widest such gap is how far a
    run may sit below its floor with nothing having regressed. A measure with no same-tree pair
    in the history gets no entry at all, so nothing is excused on a guess.

    The pair travels with the figure so the run can print it: a tolerance nobody can audit is the
    same disease in a quieter form.
    """
    if isinstance(entries, (str, os.PathLike)):
        entries = entries_of(entries, slice_name or "total")
    at_source = {}
    for point, entry in entries:
        source = entry.get("source") or point.get("source")
        if not source:
            continue
        for measure in MEASURES:
            value = entry.get(measure)
            if isinstance(value, (int, float)):
                at_source.setdefault(source, {}).setdefault(measure, []).append(float(value))
    widest = {}
    for source, measures in at_source.items():
        for measure, values in measures.items():
            if len(values) < 2:
                continue
            low, high = min(values), max(values)
            gap = high - low
            if measure not in widest or gap > widest[measure][0]:
                widest[measure] = (gap, source, low, high)
    return widest


def tolerances(history, slice_name):
    """How far each measure may sit below its floor: the widest gap between two points at one tree."""
    return {measure: found[0] for measure, found in tolerance_sources(history, slice_name).items()}


def judge(current, best, noise):
    """One line per measure: the figure, its floor, and what the measurement's own noise allows.

    The floor only rises. A run above it raises it through the history, and a run below it that
    is inside the noise passes without lowering anything. A run further below than the noise can
    explain fails, and the line says by how much.
    """
    rows = []
    short = []
    for measure in MEASURES:
        if measure not in current:
            continue
        shown = round(current[measure], 2)
        floor = best.get(measure)
        if floor is None:
            rows.append((measure, shown, None, "no floor recorded yet"))
            continue
        floor_shown = round(floor, 2)
        allowed = round(noise.get(measure, 0.0), 2)
        shortfall = round(floor_shown - shown, 2)
        if shortfall <= 0:
            state = "at or above"
        elif shortfall <= allowed:
            state = "within the noise of it (%.2f allowed)" % allowed
        else:
            state = "BELOW by %.2f (noise %.2f)" % (shortfall, allowed)
            short.append((measure, shown, floor_shown))
        rows.append((measure, shown, floor_shown, state))
    return rows, short


def main(argv=None):
    ap = argparse.ArgumentParser(description="fail only below the best this repository recorded")
    ap.add_argument("--totals", required=True, help="the gate's --totals-json output")
    ap.add_argument("--history", default="coverage-history.json")
    ap.add_argument("--slice", default=None, help="the slice these figures belong to")
    args = ap.parse_args(argv)

    try:
        current, scope = load_totals(args.totals)
    except (OSError, ValueError) as exc:
        print("coverage ratchet: no usable figures (%s)" % exc, file=sys.stderr)
        return 2
    if not current:
        print("coverage ratchet: the totals carried no measure", file=sys.stderr)
        return 2

    slice_name = args.slice or "total"
    try:
        with open(args.history, encoding="utf-8") as handle:
            document = json.load(handle)
    except (OSError, ValueError) as exc:
        print("coverage ratchet: no readable history (%s), so nothing can be held" % exc,
              file=sys.stderr)
        return 2
    entries, skipped, other_scopes = comparable(slice_entries(document, slice_name), scope)
    if other_scopes:
        print("coverage ratchet: this history records %s in scope %s and this run was judged in "
              "scope %s - a floor and a verdict from two scopes is not a comparison"
              % (slice_name, ", ".join(sorted(other_scopes)), scope), file=sys.stderr)
        return 2
    for line in skipped_note(skipped, slice_name):
        print(line)
    best = floors(entries)
    sources = tolerance_sources(entries)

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
    noise = {measure: found[0] for measure, found in sources.items()}
    print("coverage ratchet: noise, read from two points that measured the same source:")
    for measure in MEASURES:
        if measure in sources:
            gap, source, low, high = sources[measure]
            print("  %-11s %5.2f  source %s  %.2f and %.2f"
                  % (measure, round(gap, 2), source, low, high))
        else:
            print("  %-11s  0.00  no pair measured the same source, so nothing is allowed" % measure)
    print()
    rows, short = judge(current, best, noise)
    for measure, shown, floor_shown, state in rows:
        if floor_shown is None:
            print("  %-11s %6.2f%%   %s" % (measure, shown, state))
        else:
            print("  %-11s %6.2f%%   floor %6.2f%%   %s" % (measure, shown, floor_shown, state))
    print()
    if short:
        print("coverage ratchet: FAILED - %d of %d measures fell below the best this repository "
              "has recorded by more than the measurement's own noise"
              % (len(short), len(current)))
        return 1
    print("coverage ratchet: no measure fell below its floor by more than the measurement's own "
          "noise")
    return 0


if __name__ == "__main__":
    sys.exit(main())
