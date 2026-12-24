export const components = {
  sample: "示例数据",
  file: "导入表格",
  drop: "删除列",
  fill: "缺失值处理",
  scale: "标准化",
  split: "数据分割",
  linear: "线性回归",
  forest: "随机森林回归",
  svr: "支持向量回归",
  score: "回归评估",
  cv: "交叉验证",
  apply: "模型应用",
};
export type Step = keyof typeof components;
export const sources: Step[] = ["sample", "file"];
export const algorithms: Step[] = ["linear", "forest", "svr"];
export const outputs: Step[] = ["score", "cv", "apply"];
export const groups: { name: string; steps: Step[] }[] = [
  { name: "数据源", steps: sources },
  { name: "数据处理", steps: ["drop", "fill", "scale", "split"] },
  { name: "回归模型", steps: algorithms },
  { name: "验证与预测", steps: outputs },
];
export type Table = { headers: string[]; rows: string[][] };
export type Position = { x: number; y: number };
export type Config = {
  compare?: boolean;
  source?: {
    id: string;
    title: string;
    version: string;
    templateId: string;
    importedAt: number;
  };
  preparation?: ReturnType<typeof import("./prepare").prepare>["preparation"];
  cleaning?: {
    rowsBefore: number;
    rowsAfter: number;
    duplicates: boolean;
    missingTarget: boolean;
    removed: number[];
    fill: boolean;
    scale: boolean;
  }[];
  removedDuplicates?: number;
  removedTargets?: number;
  title: string;
  table: Table;
  filename: string;
  features: string[];
  target: string;
  excluded: string[];
  steps: Step[];
  links: Step[][];
  positions: Partial<Record<Step, Position>>;
  test: number;
  seed: number;
  folds: number;
  doiColumn?: string;
  trees: number;
  depth: number;
  cost: number;
  epsilon: number;
};
export type Result = {
  doiSplit?: {
    column: string;
    trainGroups: number;
    testGroups: number;
    excludedRows: number;
    overlap: number;
  };
  winner?: Step;
  comparison?: { name: Step; mae: number; rmse: number; folds: number[] }[];
  trainSize: number;
  testSize: number;
  r2: number;
  mae: number;
  rmse: number;
  points: number[][];
  cvMae?: number[];
  importance?: number[];
};
export const statuses = {
  draft: "已保存",
  queued: "排队中",
  running: "训练中",
  done: "已完成",
  failed: "失败",
};
export type Job = {
  id: string;
  title: string;
  created_at: number;
  status: keyof typeof statuses;
};
export type Detail = Job & {
  config: Config;
  result?: Result;
  error_message?: string;
};
export const endpoint = "/api/account/learning";
export function defaults(): Config {
  return {
    title: "未命名工作流",
    filename: "",
    table: { headers: [], rows: [] },
    features: [],
    target: "",
    excluded: [],
    steps: [],
    links: [],
    positions: {},
    test: 20,
    seed: 42,
    folds: 5,
    trees: 100,
    depth: 8,
    cost: 10,
    epsilon: 0.1,
  };
}

export function chain(steps: Step[]) {
  return groups
    .flatMap((g) => g.steps)
    .filter((id) => steps.includes(id) && !outputs.includes(id));
}

export function connections(steps: Step[]): Step[][] {
  const ordered = chain(steps);
  const links = ordered.slice(1).map((id, i) => [ordered[i], id]);
  const model = steps.find((s) => algorithms.includes(s));
  if (model)
    for (const id of outputs) if (steps.includes(id)) links.push([model, id]);
  if (steps.includes("split") && steps.includes("score"))
    links.push(["split", "score"]);
  return links;
}

export function layout(steps: Step[]) {
  const positions: Config["positions"] = {};
  const ordered = chain(steps);
  ordered.forEach((id, i) => {
    const slot = 6 - ordered.length + i;
    positions[id] = {
      x: (slot < 3 ? slot : 5 - slot) * 212,
      y: slot < 3 ? 0 : 132,
    };
  });
  outputs.forEach((id, i) => {
    if (steps.includes(id)) positions[id] = { x: (2 - i) * 212, y: 286 };
  });
  return positions;
}

export function validate(c: Config) {
  if (!c.title.trim()) return "请为工作流命名";
  if (!c.table.rows.length) return "请先导入训练数据";
  const missing: Step[] = ["split", "score", "apply"];
  for (const id of missing)
    if (!c.steps.includes(id)) return "请添加「" + components[id] + "」节点";
  if (!c.steps.some((id) => algorithms.includes(id))) return "请选择回归模型";
  if (!c.features.length || !c.target) return "请选择输入特征和目标列";
  if (
    c.doiColumn &&
    (!c.table.headers.includes(c.doiColumn) ||
      c.features.includes(c.doiColumn) ||
      c.target === c.doiColumn)
  )
    return "请选择独立于特征和目标的文献 DOI 列";
  if (c.features.length > 30) return "最多使用 30 个特征";
  if (c.table.rows.length < 10) return "训练数据至少需要 10 行";
  if (!Number.isInteger(c.test) || c.test < 10 || c.test > 40)
    return "测试集占比应为 10 至 40 的整数";
  if (!Number.isInteger(c.seed) || c.seed < 0 || c.seed > 2147483647)
    return "随机种子应为 0 至 2147483647 的整数";
  if (
    c.steps.includes("cv") &&
    (!Number.isInteger(c.folds) || c.folds < 2 || c.folds > 10)
  )
    return "交叉验证折数应为 2 至 10 的整数";
  if (
    c.steps.includes("forest") &&
    (!Number.isInteger(c.trees) ||
      c.trees < 1 ||
      c.trees > 200 ||
      !Number.isInteger(c.depth) ||
      c.depth < 1 ||
      c.depth > 30)
  )
    return "树的数量应为 1 至 200 的整数，深度应为 1 至 30 的整数";
  if (
    c.steps.includes("svr") &&
    (!Number.isFinite(c.cost) ||
      c.cost <= 0 ||
      c.cost > 1000 ||
      !Number.isFinite(c.epsilon) ||
      c.epsilon < 0 ||
      c.epsilon > 100)
  )
    return "惩罚系数需大于 0 且不超过 1000，容忍误差应在 0 至 100 之间";
  if (
    connections(c.steps).some(
      ([a, b]) => !c.links.some(([x, y]) => a === x && b === y),
    )
  )
    return "连线不完整，请补齐连线或点击自动连接";
  return "";
}
export function downloadCsv(filename: string, rows: (string | number)[][]) {
  const csv = rows
    .map((row) =>
      row
        .map((value) => {
          let text = String(value);
          if (
            typeof value === "string" &&
            /^[\s]*[=+@-]/.test(text) &&
            !Number.isFinite(Number(text))
          )
            text = "'" + text;
          return '"' + text.replaceAll('"', '""') + '"';
        })
        .join(","),
    )
    .join("\r\n");
  const link = document.createElement("a");
  link.href = URL.createObjectURL(
    new Blob(["\ufeff", csv], { type: "text/csv;charset=utf-8" }),
  );
  link.download = filename + ".csv";
  link.click();
  setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}
