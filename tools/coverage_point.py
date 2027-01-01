#!/usr/bin/env python3
"""Append this run's coverage to this repository's own history file.

Irvan, app chat 2026-12-26 18:52: the history lives where the work does. Each
repository with a coverage gate writes its own summary as part of its own run,
and patuh reads those files with no credential at all.

    python3 tools/coverage_point.py --jacoco path/to/jacocoTestReport.xml
    python3 tools/coverage_point.py --lcov coverage/lcov.info
    python3 tools/coverage_point.py --istanbul coverage/coverage-summary.json

One point per run, keyed on the run id, so a re-run of the same workflow - or a
second run of this script in the same job - does not duplicate it:

    {"started": "2026-12-26",
     "points": [{"run_id": "...", "run_at": "...", "statements": 100.0,
                 "branches": 100.0, "functions": 100.0, "lines": 100.0}]}

Run id and time come from GITHUB_RUN_ID and GITHUB_RUN_ATTEMPT when the script
runs in Actions; outside Actions they come from --run-id and --now, so a local
run can be recorded honestly instead of pretending to be a workflow.
"""
import argparse
import datetime
import hashlib
import json
import math
import os
import re
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
DEFAULT = os.path.join(ROOT, "coverage-history.json")


def gate_module():
    """tools/coverage-gate.py, loaded by path: its filename has a hyphen, so it cannot be imported."""
    import importlib.util
    path = os.path.join(HERE, "coverage-gate.py")
    spec = importlib.util.spec_from_file_location("coverage_gate", path)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def parse_jacoco(xml):
    """The counters this repository's gate judges on, as percentages and as the raw counts.

    The figures come from the gate's own scope rule, because the point recorded here and the
    gate that fails a run have to measure the same thing. Reading the report-level counters,
    as this did before, recorded a different measurement from the one the gate judges.

    The counts matter: one aggregate line over every repository has to weight a large
    repository above a small one, and that cannot be done from percentages (Irvan, app chat
    2026-12-26 19:16).
    """
    gate = gate_module()
    out = _with_percentages(gate.history_counts(gate.totals_from_xml(xml)))
    # The scope this point was measured in. Points written before 1 January 2027 carry no
    # marker and are the report-level figures, a different measurement; the ratchet only
    # holds a floor from points in its own scope.
    out["scope"] = "coverage-gate"
    return out


def parse_lcov(text):
    def last(key):
        found = re.findall(r"^%s:(\d+)$" % key, text, re.M)
        return int(found[-1]) if found else None
    out = {}
    for name, hit_key, total_key in (("lines", "LH", "LF"), ("branches", "BRH", "BRF"),
                                     ("functions", "FNH", "FNF")):
        hit, total = last(hit_key), last(total_key)
        if hit is not None and total:
            out[name], out[name + "_total"] = hit, total
    out.setdefault("lines", out.get("statements"))
    out["statements"] = out.get("lines")
    out["statements_total"] = out.get("lines_total")
    return _with_percentages(out)


def parse_istanbul(doc):
    total = (doc or {}).get("total") or {}
    out = {}
    for name in ("statements", "branches", "functions", "lines"):
        block = total.get(name) or {}
        if isinstance(block.get("covered"), int) and isinstance(block.get("total"), int):
            out[name], out[name + "_total"] = block["covered"], block["total"]
    return _with_percentages(out)


def _with_percentages(counts):
    """Both the percentages the page shows and the counts the aggregate needs."""
    out = {}
    for name in ("statements", "branches", "functions", "lines"):
        covered, total = counts.get(name), counts.get(name + "_total")
        out[name] = (100.0 if covered >= total else math.floor(10000.0 * covered / total) / 100.0) if covered is not None and total else None
        if covered is not None and total:
            out[name + "_covered"], out[name + "_total"] = covered, total
    return out


def load(path):
    if not os.path.exists(path):
        return {"started": datetime.date.today().isoformat(), "points": []}
    with open(path, encoding="utf-8") as f:
        doc = json.load(f)
    doc.setdefault("points", [])
    doc.setdefault("started", datetime.date.today().isoformat())
    return doc


def append(doc, point):
    """True when the point was added, False when that run is already recorded."""
    key = str(point.get("run_id"))
    for existing in doc["points"]:
        if str(existing.get("run_id")) == key:
            return False
    doc["points"].append(point)
    doc["points"].sort(key=lambda p: p.get("run_at") or "")
    return True


PRETTIER = "prettier@3.10.2"


def through_prettier(path):
    """Format the history the way the repository's own format check wants it.

    The record step wrote this file with json.dump, and Prettier puts short
    objects and arrays on one line where json.dump never does, so the next
    Code checks run failed its format group on a file the record step itself
    had produced. If Prettier cannot be reached the plain form stays: a point
    recorded in the wrong shape beats a point thrown away.
    """
    try:
        subprocess.run(
            ["npx", "--yes", PRETTIER, "--write", path],
            check=True,
            capture_output=True,
            timeout=180,
        )
    except (OSError, subprocess.SubprocessError) as exc:
        print(f"record: prettier unavailable ({exc}); keeping the plain form", file=sys.stderr)


def source_hash(commit, paths):
    """The hash of the code this measurement covers: the tree at each measured path, combined.

    Two points are comparable for noise when they measured the same code. The whole-repo tree is
    not that: a docs commit or a record commit moves the tree without touching a line the
    coverage tool measured, and a pair like that is exactly the one a tolerance has to be read
    from (pantau, 1 January 2027). So each point carries the hash of the paths its slice actually
    measures. One path is its git tree hash; several are combined in a stable order, which is one
    implementation rather than a special case.

    Returns None when the commit or a path cannot be resolved, so a point without a source hash
    simply is not comparable and no tolerance is read from it.
    """
    if not commit or not paths:
        return None
    resolved = []
    for path in sorted(set(paths)):
        try:
            done = subprocess.run(["git", "rev-parse", "%s:%s" % (commit, path)], cwd=ROOT,
                                  capture_output=True, text=True, check=True, timeout=30)
        except (OSError, subprocess.SubprocessError):
            return None
        resolved.append((path, done.stdout.strip()))
    if len(resolved) == 1:
        return resolved[0][1]
    joined = "\n".join("%s %s" % (path, sha) for path, sha in resolved)
    return hashlib.sha256(joined.encode("utf-8")).hexdigest()


def main(argv=None):
    ap = argparse.ArgumentParser(description="record this run's coverage in this repository")
    ap.add_argument("--jacoco")
    ap.add_argument("--lcov")
    ap.add_argument("--istanbul")
    ap.add_argument("--history", default=DEFAULT)
    ap.add_argument("--run-id", default=os.environ.get("GITHUB_RUN_ID"))
    ap.add_argument(
        "--source-path",
        action="append",
        default=[],
        help="a path whose code this measurement covers, or SLICE=PATH for one slice of a "
        "multi-slice point (repeatable); the point records the combined hash of them so two "
        "points that measured the same code can be compared",
    )
    ap.add_argument("--now", default=None)
    args = ap.parse_args(argv)

    counts = None
    if args.jacoco:
        counts = parse_jacoco(open(args.jacoco, encoding="utf-8").read())
    elif args.lcov:
        counts = parse_lcov(open(args.lcov, encoding="utf-8").read())
    elif args.istanbul:
        counts = parse_istanbul(json.load(open(args.istanbul, encoding="utf-8")))
    else:
        print("coverage_point: name one of --jacoco, --lcov or --istanbul", file=sys.stderr)
        return 2
    if not counts or all(v is None for k, v in counts.items() if "_" not in k):
        print("coverage_point: no counters found, so nothing was recorded", file=sys.stderr)
        return 1

    run_id = args.run_id
    if not run_id:
        print("coverage_point: no run id (set GITHUB_RUN_ID or --run-id), so a re-run "
              "could not be told from the first run", file=sys.stderr)
        return 2
    attempt = os.environ.get("GITHUB_RUN_ATTEMPT")
    if attempt and attempt != "1":
        run_id = "%s.%s" % (run_id, attempt)
    now = args.now or datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    doc = load(args.history)
    point = dict(run_id=run_id, run_at=now, **counts)
    source = source_hash("HEAD", args.source_path)
    if source:
        point["source"] = source
    # A point that names no scope or no source cannot set a floor: the ratchet skips it and says so.
    # Writing one anyway adds a line to the history that can never be compared, so the recorder
    # refuses instead of recording something the gate will have to explain away.
    missing = [name for name in ("scope", "source") if not point.get(name)]
    if missing:
        print("coverage_point: this point names no %s, so the ratchet could never compare it - "
              "nothing was recorded" % " and no ".join(missing), file=sys.stderr)
        return 2
    added = append(doc, point)
    with open(args.history, "w", encoding="utf-8") as f:
        json.dump(doc, f, indent=1)
        f.write("\n")
        through_prettier(args.history)
    print("coverage_point: %s run %s (%s lines)" % ("recorded" if added else "already recorded",
                                                    run_id, counts.get("lines")))
    return 0


if __name__ == "__main__":
    sys.exit(main())
