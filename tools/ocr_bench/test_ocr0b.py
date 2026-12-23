import json, tempfile, unittest
from importlib.util import find_spec
from pathlib import Path
from unittest.mock import patch
from tools.ocr_bench.ocr0b import benchmark, percentile, project_150k, select_threshold, slice_report

class Ocr0BTest(unittest.TestCase):
    def test_threshold_uses_positive_scores(self):
        rows = [{"score": x, "text_positive": True} for x in (1., 2., 3., 4.)] + [{"score": 100., "text_positive": False}]
        self.assertEqual(select_threshold(rows, .75), 2.)
        self.assertEqual(select_threshold(rows, .5), 3.)
    def test_threshold_keeps_tied_scores_within_recall(self):
        rows = [{"score": x, "text_positive": True} for x in (1., 1., 1., 2., 3.)]
        threshold = select_threshold(rows, .8)
        self.assertEqual(threshold, 1.)
        self.assertGreaterEqual(sum(r["score"] >= threshold for r in rows) / len(rows), .8)
    def test_report_separates_events(self):
        rows = [{"score": 2., "text_positive": True, "language": "en", "kind": "sign"},
                {"score": 0., "text_positive": True, "language": "nl", "kind": "receipt"},
                {"score": 0., "text_positive": False, "language": "unspecified", "kind": "no_text"},
                {"score": 3., "text_positive": False, "language": "unspecified", "kind": "no_text"}]
        report = slice_report(rows, 1.)["all"]
        self.assertEqual((report["false_skips"], report["no_text_pass"], report["no_text_skip"]), (1, 1, 1))
    def test_locked_prefilter(self):
        from tools.ocr_bench.ocr0b import prefilter
        with tempfile.TemporaryDirectory() as tmp:
            corpus = Path(tmp)
            (corpus / "manifest.jsonl").write_text("{}")
            with self.assertRaisesRegex(ValueError, "manifest"):
                prefilter(corpus, .99)

    def test_prefilter_freezes_before_test(self):
        from tools.ocr_bench.ocr0b import prefilter
        rows = [dict(id=str(i), path=str(i), language="nl", kind=kind, split=split)
                for i, (kind, split) in enumerate([("sign", "test"), ("sign", "dev"),
                                                   ("no_text", "test")])]
        with patch("tools.ocr_bench.ocr0b.locked_rows", return_value=rows), \
             patch("tools.ocr_bench.ocr0b.edge_score", side_effect=lambda p: (int(p.name), 5, 2.)):
            result = prefilter(Path("."), .99)
        self.assertEqual(result["threshold"], 1)
        self.assertEqual(result["test"]["nl:sign"]["false_skips"], 1)
        self.assertEqual(result["test"]["all"]["no_text_pass_rate"], 1.)
        self.assertEqual(result["test_bytes_read"], 10)
        self.assertFalse(result["recall_gate_passed"])

    def test_projection_and_percentile(self):
        result = project_150k(1., .5, 10., 20., 100.)
        self.assertAlmostEqual(result["times"]["1.0"]["hours"], 2400 / 3600)
        self.assertEqual(result["peak_ram_bound_mb"], 104.)
        self.assertEqual(percentile([4, 1, 3, 2], .95), 3)
    def test_historical_baseline_matches_published_aggregate(self):
        from tools.ocr_bench.baseline_0b import baseline
        result = baseline()
        self.assertEqual(result, json.loads(Path(__file__).with_name("baseline_0b.json").read_text()))
        self.assertEqual(result["ppocr"]["stages"]["recognizer_ms"]["n"], 125)
        self.assertIsNone(result["doctr"]["projection"]["peak_ram_bound_mb"])

    def test_projection_excludes_dev_and_disables_failed_filter(self):
        with tempfile.TemporaryDirectory() as tmp:
            corpus = Path(tmp)
            rows = [dict(id=str(i), path=str(i), split=split, width=100, height=100)
                    for i, split in enumerate(("dev", "test", "test"))]
            (corpus / "manifest.jsonl").write_text("".join(json.dumps(r) + "\n" for r in rows))
            def run(image):
                return [], 1., 1., [1000., 10., 30.][image]
            for enabled, expected in ((True, 6.), (False, 20.)):
                pf = dict(recall_gate_passed=enabled, test_admitted_ids=["1"],
                          test_pass_fraction=.5, test_mean_ms=1.)
                with patch("tools.ocr_bench.ocr0b.time.perf_counter", return_value=0.):
                    result = benchmark("ppocr", corpus, Path("models"), runner_builder=lambda *_: run,
                                       decoder=lambda path: int(Path(path).name), pf=pf)
                projection = result["projection_150000"]
                self.assertAlmostEqual(projection["times"]["1.0"]["hours"], expected / 24)

    def test_benchmark_output_contract(self):
        with tempfile.TemporaryDirectory() as tmp:
            corpus = Path(tmp); (corpus / "manifest.jsonl").write_text(json.dumps({"path": "x.png"}) + "\n")
            def runner(image):
                self.assertEqual(image, b"decoded")
                return [{"text": "x"}], 2., 3., 6.
            with patch("tools.ocr_bench.ocr0b._rss_mb", side_effect=(10., 12., 12.)):
                result = benchmark("ppocr", corpus, Path("models"), warmup=0,
                                   runner_builder=lambda models, threads: runner, decoder=lambda path: b"decoded")
        self.assertEqual(result["status"], "MEASURED")
        self.assertEqual(set(result["warm"]), {"decode_ms", "detector_ms", "recognizer_ms", "total_ms"})
        self.assertEqual(result["warm"]["detector_ms"]["median_ms"], 2.)
        self.assertEqual(result["rss"]["delta_mb"], 2.)

    @unittest.skipUnless(find_spec("onnx"), "onnx is benchmark-only")
    def test_constant_weights_become_initializers(self):
        import numpy as np
        from onnx import TensorProto, checker, helper, numpy_helper
        from tools.ocr_bench.ocr0b import lift_constants
        weight = numpy_helper.from_array(np.ones((2, 2), np.float32), "w")
        graph = helper.make_graph([
            helper.make_node("Constant", [], ["raw"], value=weight),
            helper.make_node("Identity", ["raw"], ["weight"]),
            helper.make_node("MatMul", ["x", "weight"], ["y"])], "paddle-style",
            [helper.make_tensor_value_info("x", TensorProto.FLOAT, [1, 2])],
            [helper.make_tensor_value_info("y", TensorProto.FLOAT, [1, 2])])
        model = helper.make_model(graph, ir_version=3, opset_imports=[helper.make_opsetid("", 11)])
        self.assertEqual(lift_constants(model), 1)
        checker.check_model(model)
        self.assertEqual([n.op_type for n in model.graph.node], ["MatMul"])
        self.assertEqual(model.graph.node[0].input[1], model.graph.initializer[0].name)
        self.assertEqual(lift_constants(model), 0)


if __name__ == "__main__": unittest.main()
