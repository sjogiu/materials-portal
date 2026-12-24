import type { Config, Table } from "./workflow";
export type Draft = {
  source: NonNullable<Config["source"]> | { title: string };
  paths: string[][];
  rows: Record<string, string | string[]>[];
  examples?: string[];
  skipped: Record<string, number>;
};
export const methods = {
  ignore: "忽略",
  keep: "保留",
  pending: "请选择",
  columns: "按列展开",
  rows: "按行展开",
  mean: "平均值",
  median: "中位数",
  min: "最小值",
  max: "最大值",
} as const;
export type Mode = keyof typeof methods;
const present = (s: string) => !/^(null|na|nan|n\/a)?$/i.test(s.trim());
const number = (s: string) =>
  /^[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:e[+-]?\d+)?$/i.test(s) &&
  Number.isFinite(Number(s));
export const identifier = (name: string) =>
  /(编号|序号|标识符|doi|(?:^|[ /])id$)/i.test(name);

export function describe(d: Draft) {
  const fields = d.paths.map((path, i) => ({
    i,
    path,
    name: path.map((s) => s.trim()).join(" / "),
    example: "",
    count: 0,
    width: 0,
    numeric: true,
    longest: 0,
    distinct: new Set<string>(),
  }));
  for (const row of d.rows)
    for (const [key, value] of Object.entries(row)) {
      const f = fields[+key];
      if (Array.isArray(value)) f.width = Math.max(f.width, value.length);
      const items = (Array.isArray(value) ? value : [value]).filter(present);
      if (!items.length) continue;
      f.count++;
      f.example ||= Array.isArray(value)
        ? JSON.stringify(value.slice(0, 4)) + (value.length > 4 ? "…" : "")
        : value;
      for (const item of items) {
        f.numeric &&= number(item);
        f.longest = Math.max(f.longest, item.length);
        if (f.distinct.size <= 30) f.distinct.add(item);
      }
    }
  return fields.map((f) => {
    const label = f.path.at(-1)!.trim();
    const kind = !f.count
      ? "空列"
      : /doi/i.test(label)
        ? "DOI"
        : /附件|图片|图像|文件地址|文件路径|文件名/.test(f.name) ||
            /^(https?:\/\/|data:image)/i.test(f.example)
          ? "附件或链接"
          : identifier(label)
            ? "标识符"
            : f.numeric
              ? "数值"
              : f.longest > 200
                ? "长文本"
                : f.distinct.size <= 30
                  ? "类别"
                  : "文本";
    const recommended: Mode = ["长文本", "附件或链接", "空列"].includes(kind)
      ? "ignore"
      : f.width
        ? "pending"
        : "keep";
    return {
      ...f,
      kind,
      recommended,
      numeric: f.numeric && f.count > 0,
      example: f.example.slice(0, 85),
    };
  });
}
type Field = ReturnType<typeof describe>[number];
function aggregate(values: string[], mode: Mode) {
  const nums = values.filter(present).map(Number);
  if (!nums.length) return "";
  nums.sort((a, b) => a - b);
  const mid = Math.floor(nums.length / 2);
  const result =
    mode === "mean"
      ? nums.reduce((sum, x) => sum + x / nums.length, 0)
      : mode === "min"
        ? nums[0]
        : mode === "max"
          ? nums.at(-1)!
          : nums.length % 2
            ? nums[mid]
            : nums[mid - 1] / 2 + nums[mid] / 2;
  if (!Number.isFinite(result))
    throw Error("聚合结果超出数值范围，请更换处理方式");
  return String(result);
}
export function prepare(d: Draft, fields: Field[], modes: Mode[]) {
  const headers: string[] = [],
    used = new Set<string>();
  function header(name: string) {
    let suffix = "",
      n = 1;
    for (;;) {
      const short =
        name.length + suffix.length <= 80
          ? name
          : name.slice(0, 34).replace(/[\uD800-\uDBFF]$/, "") +
            "…" +
            name.slice(-(44 - suffix.length)).replace(/^[\uDC00-\uDFFF]/, "");
      const label = short + suffix;
      if (!used.has(label)) {
        headers.push(label);
        used.add(label);
        return label;
      }
      suffix = " #" + ++n;
    }
  }
  if (modes.length !== fields.length)
    throw Error("字段设置与预览不一致，请重新选择");
  const selected = fields.filter((f) => modes[f.i] !== "ignore");
  if (!selected.length) throw Error("请至少选择一个字段");
  const plan = selected.map((f) => {
    const mode = modes[f.i];
    if (mode === "pending" || (mode === "keep" && f.width))
      throw Error("请为多值字段选择处理方式或忽略：" + f.name);
    if (!["rows", "columns", "keep"].includes(mode) && !f.numeric)
      throw Error("不能聚合非数值字段：" + f.name);
    const width = mode === "columns" ? f.width : 1;
    if (headers.length + width > 160)
      throw Error("展开后超过 160 列，请减少字段或调整展开方式");
    const columns = Array.from({ length: width }, (_, j) =>
      header(f.name + (mode === "columns" ? " [" + (j + 1) + "]" : "")),
    );
    return { field: f.i, mode, columns, path: f.path };
  });
  const rows: string[][] = [],
    repeats: number[] = [];
  let chars = 0;
  for (const [index, record] of d.rows.entries()) {
    let count = 0;
    const parts = plan.map(({ field, mode, columns }) => {
      const cell = record[field] ?? "";
      const a = Array.isArray(cell) ? cell : [cell];
      if (mode === "rows") {
        if (record[field] !== undefined) {
          if (count && count !== a.length)
            throw Error(
              "原始第 " +
                (index + 1) +
                " 行的多值字段长度不同，无法按位置配对。请调整 " +
                fields[field].name,
            );
          count = a.length;
        }
        return { series: a, static: [] };
      }
      if (mode === "columns")
        return { static: columns.map((_, j) => a[j] ?? "") };
      return { static: [mode === "keep" ? a[0] : aggregate(a, mode)] };
    });
    count ||= 1;
    if (rows.length + count > 5000)
      throw Error("按行展开后超过 5000 行，请调整处理方式");
    repeats.push(count);
    for (let j = 0; j < count; j++) {
      const row: string[] = [];
      for (const part of parts)
        if (part.series) row.push(part.series[j] ?? "");
        else row.push(...part.static);
      chars += row.reduce((n, s) => n + s.length + 3, 0);
      if (chars > 2800000)
        throw Error("展开结果过大，请减少字段或改用按列展开");
      rows.push(row);
    }
  }
  const table: Table = { headers, rows };
  const preparation = {
    originalRows: d.rows.length,
    originalColumns: fields.length,
    outputRows: rows.length,
    plan,
    ignored: fields.filter((f) => modes[f.i] === "ignore").map((f) => f.path),
    skipped: d.skipped,
    examples: d.examples,
    repeats: rows.length > d.rows.length ? repeats : undefined,
  };
  if (
    new TextEncoder().encode(JSON.stringify({ table, preparation })).length >
    2800000
  )
    throw Error("结果超过任务容量，请减少字段或排除长文本");
  return { table, preparation };
}
