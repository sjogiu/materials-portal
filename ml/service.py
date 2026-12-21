"""Private regression service. The portal provides authentication and job ownership."""
import asyncio
import csv
import math
import os
import random
import re
import time
from contextlib import asynccontextmanager, suppress
from io import BytesIO, StringIO
from pathlib import Path
from threading import BoundedSemaphore
from uuid import UUID
from zipfile import ZipFile

import joblib
import numpy as np
from fastapi import FastAPI, HTTPException, Request
from openpyxl import load_workbook
from pydantic import BaseModel, ConfigDict, Field, model_validator
from sklearn.ensemble import RandomForestRegressor
from sklearn.impute import SimpleImputer
from sklearn.linear_model import LinearRegression
from sklearn.metrics import mean_absolute_error, r2_score, root_mean_squared_error
from sklearn.model_selection import GroupKFold, GroupShuffleSplit, KFold, cross_validate, train_test_split
from sklearn.pipeline import make_pipeline
from sklearn.preprocessing import StandardScaler
from sklearn.svm import SVR

models = Path(os.environ.get("MODEL_DIR", ".runtime/models"))
slots = BoundedSemaphore(1)
MAX_ROWS = 2000
MAX_COLUMNS = 50
# File limits remain independent of the structured platform import.
TABLE_ROWS = 5000
TABLE_COLUMNS = 160


def purge_models():
    for pattern in ("*.joblib", "*.tmp"):
        for path in models.glob(pattern):
            with suppress(FileNotFoundError):
                if path.stat().st_mtime < time.time() - 30 * 86400:
                    path.unlink(missing_ok=True)


async def cleanup():
    while True:
        await asyncio.to_thread(purge_models)
        await asyncio.sleep(3600)


@asynccontextmanager
async def lifespan(app):
    task = asyncio.create_task(cleanup())
    try:
        yield
    finally:
        task.cancel()
        with suppress(asyncio.CancelledError):
            await task


app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None, lifespan=lifespan)


def check(condition, message):
    if not condition:
        raise HTTPException(400, message)


class Table(BaseModel):
    headers: list[str] = Field(min_length=1, max_length=TABLE_COLUMNS)
    rows: list[list[str]] = Field(min_length=1, max_length=TABLE_ROWS)

    @model_validator(mode="after")
    def validate_cells(self):
        check(all(h.strip() and len(h) <= 80 for h in self.headers), "请提供完整的列名，最多 80 字")
        check(len(set(self.headers)) == len(self.headers), "列名重复，请检查表头")
        for i, row in enumerate(self.rows, 2):
            check(len(row) == len(self.headers), f"第 {i} 行列数与表头不一致")
            check(all(len(v) <= 2000 for v in row), f"第 {i} 行存在超过 2000 字的单元格")
        return self


def read_rows(rows):
    headers = [str(v).strip() if v is not None else "" for v in next(rows, [])]
    check(0 < len(headers) <= MAX_COLUMNS, "请检查表头，最多 50 列")
    data = []
    for row in rows:
        values = [str(v).strip() if v is not None else "" for v in row]
        if any(values):
            check(all(len(v) <= 200 for v in values), "上传表格单元格不能超过 200 字")
            data.append(values)
            check(len(data) <= MAX_ROWS, "每次最多导入 2000 行")
    check(data, "表格没有数据行")
    return Table(headers=headers, rows=data)


@app.post("/parse")
async def parse(request: Request, kind: str, sheet: int = 0, delimiter: str = ","):
    raw = await request.body()
    check(0 < len(raw) <= 2_000_000, "请上传 2 MB 以内的非空文件")
    try:
        if kind == "csv":
            check(delimiter in (",", ";", "\t"), "不支持该分隔符")
            rows = csv.reader(StringIO(raw.decode("utf-8-sig")), delimiter=delimiter, strict=True)
            return {"table": read_rows(rows), "sheets": []}
        check(kind == "xlsx", "请选择 CSV 或 XLSX 文件")
        with ZipFile(BytesIO(raw)) as archive:
            check(sum(f.file_size for f in archive.infolist()) <= 16_000_000, "工作簿解压后过大")
        book = load_workbook(BytesIO(raw), read_only=True, data_only=True, keep_links=False)
        try:
            sheets = [w.title for w in book.worksheets]
            if sheet == -1:
                if len(sheets) > 1:
                    return {"sheets": sheets}
                sheet = 0
            check(0 <= sheet < len(book.worksheets), "工作表不存在")
            ws = book.worksheets[sheet]
            check((ws.max_row or 0) <= MAX_ROWS + 1 and (ws.max_column or 0) <= MAX_COLUMNS,
                  "工作表不能超过 2000 行数据、50 列")
            return {"table": read_rows(ws.iter_rows(values_only=True)), "sheets": sheets}
        finally:
            book.close()
    except HTTPException:
        raise
    except Exception as exc:
        raise HTTPException(400, "无法读取文件，请检查 CSV 编码、分隔符或 XLSX 工作表") from exc


@app.get("/sample")
def sample():
    # Synthetic teaching data; no experimental measurements or clinical claims.
    rng = random.Random(42)
    rows = []
    for i in range(120):
        nb, zr, ta = [round(rng.uniform(a, b), 2) for a, b in [(15, 34), (1, 9), (2, 8)]]
        modulus = 109 - 1.45 * nb - 0.65 * zr + 0.35 * ta + rng.gauss(0, 2)
        rows.append([str(v) for v in (i + 1, round(100 - nb - zr - ta, 2), nb, zr, ta, round(modulus, 2))])
    return Table(headers=["编号", "Ti (%)", "Nb (%)", "Zr (%)", "Ta (%)", "弹性模量 (GPa)"], rows=rows)


class Workflow(BaseModel):
    model_config = ConfigDict(allow_inf_nan=False)
    compare: bool = False
    doiColumn: str | None = None
    table: Table
    features: list[str] = Field(min_length=1, max_length=30)
    target: str
    excluded: list[str] = Field(default_factory=list)
    steps: list[str] = Field(max_length=10)
    links: list[list[str]] = Field(max_length=12)
    test: int = Field(ge=10, le=40)
    seed: int = Field(ge=0, le=2147483647)
    folds: int = Field(ge=2, le=10)
    trees: int = Field(ge=1, le=200)
    depth: int = Field(ge=1, le=30)
    cost: float = Field(gt=0, le=1000)
    epsilon: float = Field(ge=0, le=100)

    def algorithm(self):
        steps = set(self.steps)
        source = steps & {"file", "sample"}
        algorithm = steps & {"linear", "forest", "svr"}
        check(len(source) == len(algorithm) == 1, "选择一个数据源和一个回归模型")
        model = algorithm.pop()
        chain = [source.pop()] + [s for s in ("drop", "fill", "scale") if s in steps] + ["split", model]
        outputs = ["score", "apply"] + (["cv"] if "cv" in steps else [])
        check(len(self.steps) == len(steps) and steps == set(chain + outputs), "工作流缺少必需节点或包含未知节点")
        required = list(zip(chain, chain[1:])) + [(model, node) for node in outputs] + [("split", "score")]
        check(sorted(map(tuple, self.links)) == sorted(required), "请按数据处理、分割、训练、评估和应用的顺序连接节点")
        check("drop" in steps or not self.excluded, "请先添加删除列节点")
        check(len(set(self.features)) == len(self.features) and self.target not in self.features,
              "目标列不能作为特征，特征不能重复")
        available = set(self.table.headers) - set(self.excluded)
        check(set(self.features + [self.target]) <= available, "请检查特征列和目标列")
        return model


def numeric(table, fields):
    check(set(fields) <= set(table.headers), "缺少特征列：" + "、".join(f for f in fields if f not in table.headers))
    indexes = [table.headers.index(f) for f in fields]
    values = np.empty((len(table.rows), len(fields)))
    for i, row in enumerate(table.rows):
        for j, col in enumerate(indexes):
            raw = row[col].strip()
            if raw.lower() in ("", "null", "na", "nan", "n/a"):
                values[i, j] = np.nan
                continue
            try:
                value = float(raw)
                if not math.isfinite(value) or abs(value) > 1e15:
                    raise ValueError()
                values[i, j] = value
            except ValueError as exc:
                raise HTTPException(400, f"第 {i + 2} 行「{fields[j]}」不是有效数值") from exc
    return values


def normalize_doi(value):
    value = re.sub(r"^(?:doi\s*:\s*|https?://(?:dx\.)?doi\.org/)", "", value.strip().casefold())
    return value if re.fullmatch(r"10\.\d{4,9}/\S+", value) else ""


def split_rows(config):
    indices = np.arange(len(config.table.rows))
    if config.doiColumn is None:
        train, test = train_test_split(indices, test_size=config.test / 100, random_state=config.seed)
        return train, test, None
    column = config.doiColumn
    check(column in config.table.headers and column not in config.features + [config.target],
          "请选择独立于特征和目标的文献 DOI 列")
    pos = config.table.headers.index(column)
    groups = np.array([normalize_doi(row[pos]) for row in config.table.rows], dtype=object)
    valid = indices[groups != ""]
    check(len(valid) >= 10, "至少需要 10 行有效 DOI 数据")
    count = len(set(groups[valid]))
    check(count > math.ceil(count * config.test / 100), "有效 DOI 分组不足，请增加文献数量")
    splitter = GroupShuffleSplit(n_splits=1, test_size=config.test / 100, random_state=config.seed)
    train, test = next(splitter.split(valid, groups=groups[valid]))
    return valid[train], valid[test], groups


def validation_folds(config, train, groups):
    check(len(train) >= config.folds * 2, "训练样本不足，请减少交叉验证折数")
    if groups is None:
        return list(KFold(config.folds, shuffle=True, random_state=config.seed).split(train))
    check(len(set(groups[train])) >= config.folds, "训练集文献数少于交叉验证折数，请减少折数")
    return list(GroupKFold(config.folds).split(train, groups=groups[train]))


def fit(config):
    algorithm = config.algorithm()
    x = numeric(config.table, config.features)
    y = numeric(config.table, [config.target]).ravel()
    check(len(y) >= 10, "至少需要 10 行训练数据")
    check(np.isfinite(y).all(), "目标列存在缺失值，请补全或移除对应行")
    check(np.unique(y).size > 1, "目标列的值不能全部相同")
    fill = "fill" in config.steps
    check(fill or np.isfinite(x).all(), "特征中有空值，请添加缺失值处理节点")
    train, test, groups = split_rows(config)
    if groups is not None:
        check(np.unique(y[train]).size > 1, "训练集目标变化不足，请调整划分")
    check(len(test) >= 2 and np.unique(y[test]).size > 1, "测试集样本或目标变化不足，请调整划分")
    check(np.isfinite(x[train]).any(axis=0).all(), "训练集中存在全空特征列")
    pipeline = []
    if fill:
        pipeline.append(SimpleImputer(strategy="median", keep_empty_features=True))
    if "scale" in config.steps:
        pipeline.append(StandardScaler())
    regressors = {
        "linear": LinearRegression(),
        "forest": RandomForestRegressor(n_estimators=config.trees, max_depth=config.depth,
                                        random_state=config.seed, n_jobs=1),
        "svr": SVR(C=config.cost, epsilon=config.epsilon, max_iter=100000),
    }
    candidates = list(regressors) if config.compare else [algorithm]
    comparison = []
    if config.compare or "cv" in config.steps:
        folds = validation_folds(config, train, groups)
        for name in candidates:
            scores = cross_validate(
                make_pipeline(*pipeline, regressors[name]), x[train], y[train], cv=folds,
                scoring={"mae": "neg_mean_absolute_error", "rmse": "neg_root_mean_squared_error"},
                error_score="raise", n_jobs=1,
            )
            comparison.append({
                "name": name, "mae": float(-scores["test_mae"].mean()),
                "rmse": float(-scores["test_rmse"].mean()),
                "folds": (-scores["test_mae"]).tolist(),
            })
        comparison.sort(key=lambda item: item["mae"])
        algorithm = comparison[0]["name"]
    # Only the winner is fitted on all training rows and evaluated on the holdout.
    regressor = regressors[algorithm]
    model = make_pipeline(*pipeline, regressor)
    model.fit(x[train], y[train])
    predicted = model.predict(x[test])
    result = {
        "trainSize": len(train), "testSize": len(test),
        "r2": r2_score(y[test], predicted), "mae": mean_absolute_error(y[test], predicted),
        "rmse": root_mean_squared_error(y[test], predicted),
        "points": [[int(i) + 2, y[i], p] for i, p in zip(test, predicted)],
    }
    result["winner"] = algorithm
    if groups is not None:
        a, b = set(groups[train]), set(groups[test])
        result["doiSplit"] = {
            "column": config.doiColumn, "trainGroups": len(a), "testGroups": len(b),
            "excludedRows": len(y) - len(train) - len(test), "overlap": len(a & b),
        }
    if comparison:
        result["comparison"] = comparison
        result["cvMae"] = comparison[0]["folds"]
    if algorithm == "forest":
        result["importance"] = regressor.feature_importances_.tolist()
    return model, result


@app.post("/train/{job}")
def train(job: UUID, config: Workflow):
    check(slots.acquire(blocking=False), "计算服务繁忙，请稍后重试")
    try:
        models.mkdir(exist_ok=True, parents=True)
        model, result = fit(config)
        temp = models / f"{job}.tmp"
        try:
            joblib.dump((model, config.features, "fill" in config.steps), temp, compress=3)
            temp.replace(models / f"{job}.joblib")
        finally:
            temp.unlink(missing_ok=True)
        return result
    finally:
        slots.release()


@app.post("/remove/{job}")
def remove(job: UUID):
    (models / f"{job}.joblib").unlink(missing_ok=True)
    return {"removed": True}


@app.post("/predict/{job}")
def predict(job: UUID, table: Table):
    path = models / f"{job}.joblib"
    check(path.is_file(), "模型已过期，请重新训练")
    # Only server-created artifacts are stored in this private directory.
    model, fields, fill = joblib.load(path)
    x = numeric(table, fields)
    check(fill or np.isfinite(x).all(), "待预测特征中存在空值，请补全后重试")
    return {"values": model.predict(x).tolist()}
