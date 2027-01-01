"""The ratchet's tests, and the one that keeps the flag and the recorder honest.

The value of --totals-json is that it prints what the gate judges on, in the gate's
scope. If the flag, the gate and the recorder drift apart, the floor and the point come
from two different measurements and the first red is a number nobody changed - so that
equality is asserted here, against the gate's own words for the same report.
"""

import json
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
GATE = os.path.join(ROOT, "tools", "coverage-gate.py")
POINT = os.path.join(ROOT, "tools", "coverage_point.py")
RATCHET = os.path.join(HERE, "coverage_ratchet.py")

JACOCO = """<report name="t">
  <package name="com/x"><sourcefile name="A.kt">
    <counter type="INSTRUCTION" missed="{im}" covered="{ic}"/>
    <counter type="BRANCH" missed="0" covered="4"/>
    <counter type="METHOD" missed="0" covered="2"/>
    <counter type="LINE" missed="{lm}" covered="{lc}"/>
  </sourcefile></package>
</report>"""


class FlagMatchesTheGate(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()
        # The gate counts only files this repository has, so the fixture source file exists.
        self.source = os.path.join(ROOT, "app", "src", "main", "java", "com", "x")
        os.makedirs(self.source, exist_ok=True)
        self.own = os.path.join(self.source, "A.kt")
        open(self.own, "w").close()

    def tearDown(self):
        os.remove(self.own)
        os.rmdir(self.source)

    def report(self, im=1, ic=9, lm=1, lc=9):
        path = os.path.join(self.dir, "jacoco.xml")
        with open(path, "w", encoding="utf-8") as handle:
            handle.write(JACOCO.format(im=im, ic=ic, lm=lm, lc=lc))
        return path

    def test_the_flag_prints_what_the_gate_judges(self):
        path = self.report()
        out = subprocess.run([sys.executable, GATE, "--report", path, "--totals-json"],
                             capture_output=True, text=True, check=True)
        figures = json.loads(out.stdout)
        self.assertEqual(figures["statements"], 90.0)
        self.assertEqual((figures["statements_covered"], figures["statements_total"]), (9, 10))
        gate = subprocess.run([sys.executable, GATE, "--report", path],
                              capture_output=True, text=True)
        self.assertNotEqual(gate.returncode, 0)
        # The gate calls this measure "instructions"; the history calls it "statements".
        self.assertIn("instructions: 1 of 10 not covered", gate.stdout)

    def test_the_recorder_writes_the_gates_figures(self):
        path = self.report()
        code = ("import importlib.util,json;"
                "s=importlib.util.spec_from_file_location('cp',%r);"
                "m=importlib.util.module_from_spec(s);s.loader.exec_module(m);"
                "print(json.dumps(m.parse_jacoco(open(%r).read())))" % (POINT, path))
        out = subprocess.run([sys.executable, "-c", code], capture_output=True, text=True,
                             check=True, cwd=ROOT)
        point = json.loads(out.stdout)
        flag = json.loads(subprocess.run([sys.executable, GATE, "--report", path, "--totals-json"],
                                         capture_output=True, text=True, check=True).stdout)
        for measure in ("statements", "branches", "functions", "lines"):
            self.assertEqual(point[measure], flag[measure], measure)
            self.assertEqual(point[measure + "_total"], flag[measure + "_total"], measure)


class Ratchet(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp()

    def write(self, name, payload):
        # A point that names its scope names the source it measured: the ratchet reads a floor only
        # from a point that carries both, so a fixture meant to set one has to look like a point the
        # recorder writes.
        for point in payload.get("points", []) if isinstance(payload, dict) else []:
            for entry in [point] + list(point.get("slices") or []):
                if entry.get("scope") and not entry.get("source"):
                    entry["source"] = "fixture"
        path = os.path.join(self.dir, name)
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(payload, handle)
        return path

    def totals(self, statements):
        return self.write("totals.json", {"statements": statements, "branches": 100.0,
                                          "functions": 100.0, "lines": 90.0})

    def run_ratchet(self, totals, history):
        return subprocess.run([sys.executable, RATCHET, "--totals", totals, "--history", history],
                              capture_output=True, text=True)

    def test_at_the_floor_passes(self):
        out = self.run_ratchet(self.totals(90.0), self.write("h.json", {"points": [
            {"run_id": "1", "scope": "coverage-gate", "statements": 90.0, "branches": 100.0,
             "functions": 100.0, "lines": 90.0}]}))
        self.assertEqual(0, out.returncode, out.stdout + out.stderr)

    def test_below_the_floor_fails(self):
        out = self.run_ratchet(self.totals(80.0), self.write("h.json", {"points": [
            {"run_id": "1", "scope": "coverage-gate", "statements": 90.0, "branches": 100.0,
             "functions": 100.0, "lines": 90.0}]}))
        self.assertEqual(1, out.returncode)
        self.assertIn("statements", out.stdout)

    def test_a_first_run_records_a_baseline_and_says_it_did_not_compare(self):
        out = self.run_ratchet(self.totals(50.0), self.write("empty.json", {"points": []}))
        self.assertEqual(0, out.returncode)
        self.assertIn("recorded a baseline", out.stdout)
        self.assertIn("did not compare", out.stdout)

    def test_a_point_that_names_no_scope_or_source_sets_no_floor_and_says_so(self):
        """A point missing its scope or the source it measured cannot be shown to be the same
        measurement of the same code, so it is not comparable and sets no floor."""
        out = self.run_ratchet(self.totals(50.0), self.write("old.json", {"points": [
            {"run_id": "1", "statements": 96.77, "branches": 81.14, "functions": 99.26,
             "lines": 99.65}]}))
        self.assertEqual(0, out.returncode)
        self.assertIn("not comparable and set no floor", out.stdout)
        self.assertIn("recorded a baseline", out.stdout)

    def test_two_named_scopes_are_refused_rather_than_compared(self):
        """A floor recorded in one scope and a verdict computed in another is not a comparison."""
        out = self.run_ratchet(self.totals(90.0), self.write("h.json", {"points": [
            {"run_id": "1", "scope": "other-gate", "statements": 90.0, "branches": 90.0,
             "functions": 90.0, "lines": 90.0}]}))
        self.assertEqual(2, out.returncode)
        self.assertIn("two scopes is not a comparison", out.stderr)

    def test_a_partial_read_is_exit_two(self):
        out = self.run_ratchet(self.write("p.json", {"statements": 90.0}),
                               self.write("h.json", {"points": [
                                   {"run_id": "1", "scope": "coverage-gate", "statements": 90.0,
                                    "branches": 100.0, "functions": 100.0, "lines": 90.0}]}))
        self.assertEqual(2, out.returncode)
        self.assertIn("partial read", out.stderr)

    def test_a_difference_too_small_to_print_is_not_a_loss(self):
        """The figure is a full-precision float; the page records and prints two decimals.
        44.7685 against a floor of 44.77 prints as a tie on both sides, so it is not a loss."""
        out = self.run_ratchet(self.totals(44.7685), self.write("h.json", {"points": [
            {"run_id": "1", "scope": "coverage-gate", "statements": 44.77, "branches": 100.0,
             "functions": 100.0, "lines": 90.0}]}))
        self.assertEqual(0, out.returncode, out.stdout + out.stderr)

    def test_a_drop_the_page_can_show_still_fails(self):
        """44.76 against a floor of 44.77 differs in the printed digits, so it is a loss."""
        out = self.run_ratchet(self.totals(44.76), self.write("h.json", {"points": [
            {"run_id": "1", "scope": "coverage-gate", "statements": 44.77, "branches": 100.0,
             "functions": 100.0, "lines": 90.0}]}))
        self.assertEqual(1, out.returncode)
        self.assertIn("statements", out.stdout)

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import coverage_ratchet as ratchet  # noqa: E402


sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import coverage_ratchet as ratchet  # noqa: E402


class Noise(unittest.TestCase):
    """The floor is the best ever recorded; the noise is how far the figure moves by itself."""

    def history(self, points):
        handle = tempfile.NamedTemporaryFile("w", suffix=".json", delete=False, encoding="utf-8")
        with handle:
            json.dump({"points": points}, handle)
        self.addCleanup(os.unlink, handle.name)
        return handle.name

    def test_the_tolerance_is_the_widest_gap_between_two_points_of_one_source(self):
        history = self.history([
            {"run_id": "1", "source": "s1", "scope": "coverage-gate",
             "statements": 87.46, "branches": 72.73, "functions": 86.61, "lines": 87.46},
            {"run_id": "2", "source": "s1", "scope": "coverage-gate",
             "statements": 87.56, "branches": 72.99, "functions": 86.61, "lines": 87.56},
            {"run_id": "3", "source": "s2", "scope": "coverage-gate",
             "statements": 80.00, "branches": 60.00, "functions": 86.61, "lines": 80.00},
        ])
        noise = ratchet.tolerances(history, "total")
        self.assertAlmostEqual(noise["statements"], 0.10, places=6)
        self.assertAlmostEqual(noise["branches"], 0.26, places=6)
        # A measure that reads the same at both points has no gap to allow.
        self.assertAlmostEqual(noise["functions"], 0.00, places=6)

    def test_a_measure_with_no_same_source_pair_has_no_tolerance(self):
        history = self.history([
            {"run_id": "1", "source": "s1", "scope": "coverage-gate",
             "statements": 90.0, "branches": 90.0, "functions": 90.0, "lines": 90.0},
            {"run_id": "2", "source": "s2", "scope": "coverage-gate",
             "statements": 80.0, "branches": 80.0, "functions": 80.0, "lines": 80.0},
        ])
        self.assertEqual(ratchet.tolerances(history, "total"), {})

    def test_a_run_inside_the_noise_passes_and_a_drop_past_it_fails(self):
        # pantau's own llvm-cov points: 87.54 recorded against a 87.56 floor, with 0.10 of
        # noise the same tree has already shown, is not a regression.
        current = {"statements": 87.54, "branches": 72.99, "functions": 86.86, "lines": 87.54}
        best = {"statements": 87.56, "branches": 73.04, "functions": 86.87, "lines": 87.56}
        noise = {"statements": 0.10, "branches": 0.26, "functions": 0.26, "lines": 0.10}
        _rows, short = ratchet.judge(current, best, noise)
        self.assertEqual(short, [])
        current["statements"] = 86.5
        _rows, short = ratchet.judge(current, best, noise)
        self.assertEqual([measure for measure, _shown, _floor in short], ["statements"])


    def test_two_points_at_different_trees_with_the_same_source_set_the_tolerance(self):
        # The case that bit us: pantau's run changed only the ratchet, so the whole-repo tree
        # moved while the Rust source did not. Comparability is the source hash, not the tree.
        history = self.history([
            {"run_id": "1", "tree": "tree-a", "source": "same", "scope": "coverage-gate",
             "statements": 87.56, "branches": 73.04, "functions": 86.87, "lines": 87.56},
            {"run_id": "2", "tree": "tree-b", "source": "same", "scope": "coverage-gate",
             "statements": 87.54, "branches": 72.63, "functions": 86.86, "lines": 87.54},
        ])
        noise = ratchet.tolerances(history, "total")
        self.assertAlmostEqual(noise["statements"], 0.02, places=6)
        self.assertAlmostEqual(noise["branches"], 0.41, places=6)
        current = {"statements": 87.54, "branches": 72.63, "functions": 86.86, "lines": 87.54}
        best = {"statements": 87.56, "branches": 73.04, "functions": 86.87, "lines": 87.56}
        _rows, short = ratchet.judge(current, best, noise)
        self.assertEqual(short, [])


if __name__ == "__main__":
    unittest.main()
