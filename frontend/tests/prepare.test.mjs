import test from "node:test";
import assert from "node:assert/strict";
import { describe, prepare } from "../src/learning/prepare.ts";
import { clean, profile, related } from "../src/learning/quality.ts";
function draft(names, rows) {
  return {
    paths: names.map((n) => [n]),
    rows: rows.map((r) => Object.fromEntries(r.entries())),
    skipped: {},
    source: { title: "测试" },
  };
}
test("user chooses how to handle measurements; source remains unchanged", () => {
  const d = draft(
    ["材料", "粒径", "时间", "附件", "文献DOI"],
    [
      ["钛", ["1", "", "5"], ["2", "3", "4"], "a.png", "10.1000/x"],
      ["铜", ["4"], ["7"], "", ""],
    ],
  );
  const original = structuredClone(d);
  const f = describe(d);
  const modes = f.map((x) => x.recommended);
  assert.deepEqual(modes, ["keep", "pending", "pending", "ignore", "keep"]);
  assert.throws(() => prepare(d, f, modes), /多值/);
  const r = prepare(d, f, ["keep", "rows", "rows", "ignore", "keep"]);
  assert.deepEqual(r.table.rows, [
    ["钛", "1", "2", "10.1000/x"],
    ["钛", "", "3", "10.1000/x"],
    ["钛", "5", "4", "10.1000/x"],
    ["铜", "4", "7", ""],
  ]);
  assert.deepEqual(r.preparation.repeats, [3, 1]);
  assert.deepEqual(
    prepare(d, f, ["keep", "columns", "mean", "ignore", "ignore"]).table
      .rows[1],
    ["铜", "4", "", "", "7"],
  );
  for (const [m, n] of Object.entries({ mean: 3, median: 3, min: 1, max: 5 }))
    assert.equal(
      +prepare(d, f, ["ignore", m, "ignore", "ignore", "ignore"]).table
        .rows[0][0],
      n,
    );
  assert.deepEqual(d, original);
});
test("reject mismatched series, oversized output and nonnumeric aggregation", () => {
  const d = draft(
    ["a", "b"],
    [
      [
        ["x", "y"],
        ["1", "2", "3"],
      ],
    ],
  );
  assert.throws(() => prepare(d, describe(d), ["rows", "rows"]), /长度不同/);
  assert.throws(() => prepare(d, describe(d), ["mean", "ignore"]), /非数值/);
  const w = draft(["x"], [[Array(5000).fill("1")], [["2"]]]);
  assert.throws(() => prepare(w, describe(w), ["rows"]), /5000/);
  assert.throws(() => prepare(w, describe(w), ["columns"]), /160/);
});
test("collision-safe aliases and ignored text retained in the plan", () => {
  const a = "温度".repeat(60),
    d = draft([a, " " + a, "摘要"], [["3", "4", "a".repeat(300)]]);
  const f = describe(d);
  const r = prepare(
    d,
    f,
    f.map((x) => x.recommended),
  );
  assert.equal(new Set(r.table.headers).size, 2);
  assert.ok(r.table.headers.every((h) => h.length <= 80));
  assert.equal(r.preparation.plan[0].path[0], a);
  assert.deepEqual(r.preparation.ignored, [["摘要"]]);
});
test("manual exclusions, duplicates and missing targets counted separately", () => {
  const t = {
    headers: ["x", "y"],
    rows: [
      ["1", "1"],
      ["1", "1"],
      ["2", "2"],
      ["3", ""],
      ["4", "4"],
      ["100", "100"],
    ],
  };
  assert.equal(profile(t)[0].unusual, 1);
  const r = clean(t, "y", true, true, new Set([5]));
  assert.equal(r.removedDuplicates, 1);
  assert.equal(r.removedTargets, 1);
  assert.equal(r.table.rows.length, 3);
  assert.equal(related(r.table, ["x", "y"]).length, 1);
});

test("DOI links are retained, including when only numeric fields and DOI are selected", () => {
  const data = draft(
    ["文献DOI", "附件地址"],
    [["https://doi.org/10.1234/abc", "https://example.org/file.pdf"]],
  );
  const f = describe(data);
  assert.equal(f[0].kind, "DOI");
  assert.deepEqual(
    f.map((x) => x.recommended),
    ["keep", "ignore"],
  );
});
