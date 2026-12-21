import asyncio
import os
import tempfile
import unittest
from io import BytesIO
from pathlib import Path
from unittest.mock import AsyncMock, patch
from uuid import uuid4

import numpy as np
from fastapi import HTTPException
from openpyxl import Workbook

import service as ml


def workflow(algorithm="linear"):
    table = ml.sample()
    steps = ["sample", "drop", "fill", "scale", "split", algorithm, "score", "cv", "apply"]
    links = list(zip(steps[:5], steps[1:6])) + [(algorithm, s) for s in steps[6:]] + [("split", "score")]
    return ml.Workflow(table=table, features=table.headers[1:-1], target=table.headers[-1],
                       excluded=["编号"], steps=steps, links=links, test=20,
                       seed=42, folds=3, trees=8, depth=8, cost=10, epsilon=0.1)


def parse(raw, kind="csv", **kwargs):
    request = AsyncMock()
    request.body.return_value = raw
    return asyncio.run(ml.parse(request, kind, **kwargs))


class RegressionTests(unittest.TestCase):
    def test_doi_split(self):
        cfg = workflow()
        cfg.doiColumn = cfg.table.headers[0]
        for i, row in enumerate(cfg.table.rows):
            row[0] = ("doi:10.1234/A" if i % 2 else " https://doi.org/10.1234/a") + str(i // 2)
        cfg.table.rows[0][0] = ""
        cfg.table.rows[1][0] = "invalid"
        train, test, groups = ml.split_rows(cfg)
        self.assertEqual(groups[2], groups[3])
        self.assertTrue(set(groups[train]).isdisjoint(groups[test]))
        self.assertEqual(set(train) | set(test), set(range(2, len(groups))))
        np.testing.assert_array_equal(test, ml.split_rows(cfg)[1])
        for a, b in ml.validation_folds(cfg, train, groups):
            self.assertTrue(set(groups[train[a]]).isdisjoint(groups[train[b]]))
        result = ml.fit(cfg)[1]
        self.assertEqual(result["doiSplit"]["excludedRows"], 2)
        self.assertEqual([p[0] - 2 for p in result["points"]], test.tolist())

    def test_invalid_doi_split(self):
        cfg = workflow()
        for column in ("unknown", cfg.target, cfg.features[0], cfg.table.headers[0]):
            cfg.doiColumn = column
            with self.assertRaises(HTTPException):
                ml.split_rows(cfg)
        for i, row in enumerate(cfg.table.rows):
            row[0] = f"10.1234/{i % 3}"
        train, _, groups = ml.split_rows(cfg)
        with self.assertRaises(HTTPException):
            ml.validation_folds(cfg, train, groups)

    def test_platform_full_size(self):
        cfg = workflow()
        cfg.table = ml.Table(headers=["x", "y"] + [f"c{i}" for i in range(55)],
                             rows=[[str(i), str(2*i)] + [""]*55 for i in range(3228)])
        cfg.features, cfg.target, cfg.excluded = ["x"], "y", []
        model, result = ml.fit(cfg)
        self.assertEqual(result["trainSize"] + result["testSize"], 3228)
        self.assertAlmostEqual(model.predict([[123]])[0], 246)

    def test_csv_and_excel(self):
        data = parse("\ufeff列一;列二\n1;2\n".encode(), delimiter=";")
        self.assertEqual(data["table"].headers, ["列一", "列二"])
        book = Workbook()
        ws = book.create_sheet("实验")
        ws.append(["Nb", "Ta"])
        ws.append([1, None])
        data = BytesIO()
        book.save(data)
        self.assertEqual(parse(data.getvalue(), "xlsx", sheet=-1)["sheets"][1], "实验")
        parsed = parse(data.getvalue(), "xlsx", sheet=1)
        self.assertEqual(parsed["sheets"][1], "实验")
        self.assertEqual(parsed["table"].rows, [["1", ""]])

    def test_bad_inputs(self):
        for raw in (b"a,a\n1,2", b"a,b\n1", b"a\n" + b"1\n" * 2001, b"x" * 2000001):
            with self.assertRaises(HTTPException):
                parse(raw)
        with self.assertRaises(HTTPException):
            parse(b"not a workbook", "xlsx")

    def test_graph_and_feature_validation(self):
        for change in (lambda c: c.links.pop(), lambda c: c.steps.append("other"),
                       lambda c: c.features.append(c.target), lambda c: c.features.append("编号"),
                       lambda c: c.table.rows[0].__setitem__(-1, ""),
                       lambda c: c.table.rows[1].__setitem__(1, "inf")):
            config = workflow()
            change(config)
            with self.assertRaises(HTTPException):
                ml.fit(config)

    def test_holdout_never_changes_fitted_parameters_or_cv(self):
        config = workflow()
        config.table.rows[2][1] = ""
        original, report = ml.fit(config)
        for row, _, _ in report["points"]:
            config.table.rows[row - 2][1] = "99999"
        changed, second = ml.fit(config)
        np.testing.assert_allclose(original[0].statistics_, changed[0].statistics_)
        np.testing.assert_allclose(original[1].mean_, changed[1].mean_)
        np.testing.assert_allclose(report["cvMae"], second["cvMae"])
        self.assertNotEqual(report["mae"], second["mae"])

    def test_training_prediction_and_delete(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(ml, "models", Path(directory)):
            for name in ("linear", "forest", "svr"):
                job, config = uuid4(), workflow(name)
                report = ml.train(job, config)
                self.assertEqual((report["trainSize"], report["testSize"]), (96, 24))
                self.assertEqual(len(report["cvMae"]), 3)
                self.assertEqual("importance" in report, name == "forest")
                table = config.table
                reverse = ml.Table(headers=table.headers[::-1], rows=[r[::-1] for r in table.rows])
                values = ml.predict(job, reverse)["values"]
                for index, _, prediction in report["points"]:
                    self.assertAlmostEqual(values[index - 2], prediction)
                with self.assertRaises(HTTPException):
                    ml.predict(job, ml.Table(headers=["other"], rows=[["1"]]))
                ml.remove(job)
                with self.assertRaises(HTTPException):
                    ml.predict(job, table)

    def test_automatic_selection_uses_only_training_folds(self):
        config = workflow()
        config.compare = True
        model, first = ml.fit(config)
        self.assertEqual(len(first["comparison"]), 3)
        self.assertEqual(first["winner"], min(first["comparison"], key=lambda r: r["mae"])["name"])
        for index, _, _ in first["points"]:
            config.table.rows[index - 2][-1] = str(index * 100)
        _, changed = ml.fit(config)
        self.assertEqual(first["comparison"], changed["comparison"])
        self.assertNotEqual(first["mae"], changed["mae"])

    def test_retention(self):
        with tempfile.TemporaryDirectory() as directory, patch.object(ml, "models", Path(directory)):
            old, new = [ml.models / f"{uuid4()}.joblib" for _ in range(2)]
            old.touch()
            new.touch()
            os.utime(old, (1, 1))
            ml.purge_models()
            self.assertFalse(old.exists())
            self.assertTrue(new.exists())


if __name__ == "__main__":
    unittest.main()
