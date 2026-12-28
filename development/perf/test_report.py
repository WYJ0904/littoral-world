"""Arithmetic and file-format checks only. All synthetic input stays in a temporary folder."""
import csv
import json
from pathlib import Path
import tempfile
import unittest

import report

MS = report.MILLI
SECOND = report.NS


class ReportTests(unittest.TestCase):
    def test_count_rate_slow_one_percent_and_stalls(self):
        # 101 intervals => slowest 2 intervals. Exactly 50 ms is not a >50 ms frame.
        stamps = [10*MS]
        for delay in [10]*99 + [50, 100]:
            stamps.append(stamps[-1]+delay*MS)
        x = report.frames(stamps, 1200*MS)
        self.assertEqual((x["frames"], x["frame_intervals"], x["fps"]), (102, 101, 85))
        self.assertEqual((x["frame_ms_p95"], x["frame_ms_p99"], x["frame_over50"]), (10, 50, 1))
        self.assertEqual((x["first_gap_ms"], x["final_gap_ms"], x["low_1pct_n"]), (10, 50, 2))
        self.assertAlmostEqual(x["low_1pct_fps"], 1000/75)
        self.assertGreater(x["frame_ms_sd"], 0)

    def test_bad_timestamps_and_one_frame(self):
        with self.assertRaises(ValueError):
            report.frames([100, 100], SECOND)
        self.assertIsNone(report.frames([10*MS], SECOND)["low_1pct_fps"])
        self.assertIsNone(report.frames([], SECOND)["frame_ms_p99"])

    def test_ticks_exclude_sleep_and_keep_open_tail(self):
        data = [(-5*MS, 10*MS, 33, 50*MS, False), (50*MS, 60*MS, 34, 50*MS, False),
                (100*MS, 180*MS, 35, 50*MS, False), (200*MS, 210*MS, 35, 50*MS, True)]
        x = report.ticks(data, 230*MS, 300*MS)
        self.assertEqual((x["ticks"], x["tps"], x["paused_ticks"]), (2, 10, 1))
        self.assertEqual((x["tick_ms_mean"], x["tick_budget_pct"], x["ticks_over_budget_pct"]), (45, 90, 50))
        self.assertEqual((x["tick_busy_pct"], x["tick_tail_lower_ms"]), (60, 70))
        self.assertEqual(x["tick_sequence_gaps"], 0)
        with self.assertRaises(ValueError):
            report.ticks(data, 205*MS, 300*MS)

    def test_pid_and_half_open_time_window(self):
        rows = [dict(pid=pid, epoch_ns=t, rss_MiB=v) for pid, t, v in
                ((1, 0, "100"), (1, 1, "0"), (1, 2, "10"), (2, 2, "100"), (1, 3, "100"))]
        notes = []
        x = report.resources(rows, 1, 1, 3, 500, notes)
        self.assertEqual((x["samples"], x["rss_MiB_mean"], x["rss_MiB_peak"]), (2, 5, 10))
        self.assertIsNone(x["vram_process_MiB_mean"])
        self.assertTrue(notes)

    def test_complete_run_and_reject_truncation(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder)
            settings = dict(width=1920, height=1080, config=dict(profile=2), gpu="TEST ONLY",
                            backend="test", gpuDriver="test", shaderActive=True, resources=[],
                            java="test", maxHeapMiB=1, processors=1, view=1, simulation=1,
                            vsync=False, activeFpsLimit=260, gameMode="SURVIVAL")
            meta = dict(pid=4, scene="survival", presents=101, loops=101, ticks=1, openTick=False,
                        interruptedLoops=0, dropped=0, startSettings=settings, endSettings=settings, marks=[],
                        begin=dict(monoNs=0, epochNs=SECOND, uncertaintyNs=0),
                        end=dict(monoNs=SECOND, epochNs=2*SECOND, uncertaintyNs=0))
            sidecar = path/"perf-survival.json"
            sidecar.write_text(json.dumps(meta))
            headers = "kind,start_ns,end_ns,tick,budget_ns,paused\n"
            data = "".join(f"{key},{i*10*MS},,,,\n" for key in ("present", "loop") for i in range(101))
            raw = path/"perf-survival.csv"
            raw.write_text(headers+data+"tick,0,5000000,42,50000000,false\n")
            (path/"sensors.csv").write_text("pid,epoch_ns,rss_MiB\n4,1500000000,1\n")
            (path/"client.log").write_text("[LW3QA] 1200 RUN shot example\n")
            r = report.run(path)
            self.assertTrue(any("截图" in x for x in r["windows"][0]["warnings"]))
            report.write([r], path)
            self.assertEqual(len(report.run(path)["windows"]), 1)
            with (path/"perf-summary.csv").open("r", encoding="utf-8-sig") as f:
                self.assertEqual(next(csv.DictReader(f))["fps"], "101.0")
            self.assertIn("1% Low", (path/"perf-report.md").read_text("utf-8"))
            self.assertEqual(report.read_json(path/"perf-summary.json")[0]["windows"][0]["metrics"]["samples"], 1)
            meta["end"]["epochNs"] += 100*MS
            sidecar.write_text(json.dumps(meta))
            self.assertEqual(report.run(path)["windows"][0]["metrics"]["samples"], 0)
            raw.write_text(headers+data)
            with self.assertRaisesRegex(ValueError, "incomplete CSV"):
                report.run(path)


if __name__ == "__main__":
    unittest.main()
