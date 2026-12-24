<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from "vue";
import {
  VueFlow,
  Handle,
  Position,
  MarkerType,
  useVueFlow,
  type Connection,
  type NodeDragEvent,
} from "@vue-flow/core";
import "@vue-flow/core/dist/style.css";
import "@vue-flow/core/dist/theme-default.css";
import { api, notify, send } from "../api";
import {
  algorithms,
  chain,
  components,
  connections,
  defaults,
  downloadCsv,
  endpoint,
  groups,
  layout,
  outputs,
  sources,
  statuses,
  validate,
  type Config,
  type Detail,
  type Job,
  type Step,
  type Table,
} from "../learning/workflow";
import type { Position as Point } from "../learning/workflow";
import TableImport from "../learning/TableImport.vue";
import ModelResults from "../learning/ModelResults.vue";
import "../styles/learning.css";

const config = ref<Config>(defaults());
const selected = ref<Step>();
const tab = ref("数据预览");
const jobs = ref<Job[]>([]);
const current = ref<Detail>();
const history = ref<HTMLDialogElement>();
const busy = ref(false);
const saved = ref("");
const error = ref("");
const flow = useVueFlow();
const data = computed(() => config.value.table);
const columns = computed(() =>
  data.value.headers.filter((h) => !config.value.excluded.includes(h)),
);
const model = computed(() =>
  config.value.steps.find((id) => algorithms.includes(id)),
);
const steps = computed(() => config.value.steps);
const changed = computed(() => JSON.stringify(config.value) !== saved.value);
const trainingKey = ({ positions, title, ...training }: Config) =>
  JSON.stringify(training);
const result = computed(() =>
  current.value?.result &&
  trainingKey(current.value.config) === trainingKey(config.value)
    ? current.value.result
    : undefined,
);
const running = computed(
  () => current.value && ["running", "queued"].includes(current.value.status),
);
const nodes = computed(() => {
  const ordered = chain(steps.value);
  return steps.value.map((id) => {
    const slot = outputs.includes(id)
      ? 6
      : 6 - ordered.length + ordered.indexOf(id);
    const input =
      slot === 6 || slot === 3
        ? Position.Top
        : slot < 3
          ? Position.Left
          : Position.Right;
    const output =
      slot === 5 || slot === 2
        ? Position.Bottom
        : slot < 2
          ? Position.Right
          : Position.Left;
    return {
      id,
      type: "step",
      position: { ...config.value.positions[id]! },
      data: { label: components[id], input, output },
    };
  });
});
const edges = computed(() =>
  config.value.links.map(([source, target]) => ({
    id: source + "-" + target,
    source,
    target,
    sourceHandle: source === "split" && target === "score" ? "test" : "out",
    markerEnd: MarkerType.ArrowClosed,
    animated: !!running.value,
    label:
      source === "split" ? (target === "score" ? "测试" : "训练") : undefined,
  })),
);
const summary = computed<Record<Step, string>>(() => {
  const c = config.value;
  return {
    sample: "模拟钛合金 · " + data.value.rows.length + " 行",
    file: c.filename || "选择文件",
    drop: c.excluded.length + " 列已排除",
    fill: "训练集列中位数",
    scale: "零均值 · 单位方差",
    split: "训练 " + (100 - c.test) + "% · 测试 " + c.test + "%",
    linear: "最小二乘",
    forest: c.trees + " 棵树 · 深度 " + c.depth,
    svr: "RBF · C = " + c.cost,
    score: "R² / MAE / RMSE",
    cv: c.folds + " 折 · MAE",
    apply: "单条 / 批量预测",
  };
});
let timer: number | undefined;
let generation = 0;
onBeforeUnmount(() => {
  generation++;
  clearTimeout(timer);
});
async function fitCanvas() {
  await nextTick();
  requestAnimationFrame(() => flow.fitView({ padding: 0.13, maxZoom: 1.12 }));
}
function reset() {
  generation++;
  clearTimeout(timer);
  current.value = undefined;
  saved.value = "";
  error.value = "";
  tab.value = "数据预览";
  selected.value = undefined;
  config.value = defaults();
}
function canReplace() {
  return (
    !changed.value ||
    !steps.value.length ||
    window.confirm("当前改动尚未保存，继续切换工作流？")
  );
}
function reconnect(rearrange = false) {
  const c = config.value;
  c.links = connections(c.steps);
  if (rearrange) c.positions = layout(c.steps);
  fitCanvas();
}
function loadTable(table: Table, filename: string) {
  const c = config.value;
  delete c.source;
  delete c.preparation;
  delete c.cleaning;
  delete c.doiColumn;
  delete c.removedDuplicates;
  delete c.removedTargets;
  c.table = table;
  c.filename = filename;
  c.excluded = [];
  c.target = table.headers.at(-1) ?? "";
  c.features = table.headers.filter(
    (h) =>
      h !== c.target &&
      !/^(编号|id|序号)$/i.test(h) &&
      table.rows.every(
        (r) =>
          /^(null|na|nan|n\/a)?$/i.test(r[table.headers.indexOf(h)]) ||
          Number.isFinite(Number(r[table.headers.indexOf(h)])),
      ),
  );
  tab.value = "数据预览";
}
async function loadExample() {
  if (!canReplace()) return;
  busy.value = true;
  try {
    const table = await api<Table>(endpoint + "/sample");
    reset();
    config.value.title = "钛合金弹性模量预测";
    config.value.steps = [
      "sample",
      "drop",
      "fill",
      "scale",
      "split",
      "forest",
      "score",
      "cv",
      "apply",
    ];
    loadTable(table, "钛合金模拟数据");
    config.value.excluded = ["编号"];
    selected.value = "forest";
    reconnect(true);
    saved.value = JSON.stringify(config.value);
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
function remove(id: Step) {
  const c = config.value;
  c.steps = c.steps.filter((k) => k !== id);
  delete c.positions[id];
  if (sources.includes(id)) loadTable({ headers: [], rows: [] }, "");
  if (id === "drop") c.excluded = [];
  const initial = defaults();
  if (id === "cv") c.folds = initial.folds;
  if (id === "forest") {
    c.trees = initial.trees;
    c.depth = initial.depth;
  }
  if (id === "svr") {
    c.cost = initial.cost;
    c.epsilon = initial.epsilon;
  }
  selected.value = undefined;
  reconnect(true);
}
async function add(id: Step, point?: Point) {
  if (steps.value.includes(id)) {
    selected.value = id;
    return;
  }
  let sample: Table | undefined;
  if (id === "sample") {
    busy.value = true;
    try {
      sample = await api<Table>(endpoint + "/sample");
    } catch (e) {
      notify((e as Error).message, true);
      return;
    } finally {
      busy.value = false;
    }
  }
  const c = config.value;
  const replace = groups
    .filter((g) => g.steps === sources || g.steps === algorithms)
    .find((g) => g.steps.includes(id));
  const old = replace?.steps.find((x) => c.steps.includes(x));
  if (old) remove(old);
  c.steps.push(id);
  if (sample) loadTable(sample, "钛合金模拟数据");
  selected.value = id;
  if (point) c.positions[id] = point;
  reconnect(!point);
}
function dropStep(event: DragEvent) {
  const step = event.dataTransfer?.getData("application/learning-step") as Step;
  if (Object.hasOwn(components, step)) {
    const point = flow.screenToFlowCoordinate({
      x: event.clientX,
      y: event.clientY,
    });
    add(step, { x: point.x - 73, y: point.y - 30 });
  }
}
function connect({ source, target }: Connection) {
  const pair = connections(steps.value).find(
    ([s, t]) => s === source && t === target,
  );
  if (!pair)
    return notify("连接方向或节点类型不匹配，请使用自动连接查看有效流程", true);
  if (!config.value.links.some(([s, t]) => s === source && t === target))
    config.value.links.push(pair);
}
function move({ nodes }: NodeDragEvent) {
  for (const node of nodes)
    config.value.positions[node.id as Step] = {
      x: node.position.x,
      y: node.position.y,
    };
}
function updateFields() {
  const c = config.value;
  if (!columns.value.includes(c.target)) c.target = "";
  c.features = c.features.filter(
    (h) => columns.value.includes(h) && h !== c.target,
  );
}
function choose(id: Step) {
  selected.value = id;
  if (id === "score" || id === "cv")
    tab.value = result.value ? "评估报告" : "执行日志";
  else if (id === "apply") tab.value = result.value ? "新数据预测" : "执行日志";
  else tab.value = "数据预览";
}
async function openJob(id: string) {
  clearTimeout(timer);
  const request = ++generation;
  try {
    // Poll the small history response, not the full training table.
    if (current.value?.id === id && running.value) {
      const list = await api<Job[]>(endpoint + "/jobs");
      if (request !== generation) return;
      const progress = list.find((job) => job.id === id);
      if (progress && ["running", "queued"].includes(progress.status)) {
        current.value.status = progress.status;
        timer = window.setTimeout(() => openJob(id), 2000);
        return;
      }
    }
    const job = await api<Detail>(endpoint + "/jobs/" + id);
    if (request !== generation) return;
    if (
      current.value?.id !== id ||
      (job.config.compare && job.result?.winner)
    ) {
      config.value = structuredClone(job.config);
      if (job.config.compare && job.result?.winner) {
        const c = config.value;
        const winner = job.result.winner;
        c.steps = c.steps.map((id) => (algorithms.includes(id) ? winner : id));
        c.positions = layout(c.steps);
        c.links = connections(c.steps);
        job.config = {
          ...job.config,
          steps: c.steps,
          links: c.links,
          positions: c.positions,
        };
      }
      saved.value = JSON.stringify(config.value);
      selected.value = model.value ?? steps.value[0];
      fitCanvas();
    }
    current.value = job;
    error.value = job.error_message || "";
    if (running.value) {
      tab.value = "执行日志";
      timer = window.setTimeout(() => openJob(id), 2000);
    } else
      tab.value = job.result
        ? "评估报告"
        : job.status === "draft"
          ? "数据预览"
          : "执行日志";
  } catch (e) {
    if (request !== generation) return;
    current.value = undefined;
    error.value = (e as Error).message + "，请在历史任务中重新打开";
  }
}
async function save(run: boolean) {
  const c = config.value;
  if (busy.value || running.value) return;
  error.value = run ? validate(c) : "";
  if (!c.title.trim() || !steps.value.length)
    error.value = "请填写名称并添加节点";
  if (error.value) return;
  busy.value = true;
  try {
    // The canvas runs the single model explicitly selected on its graph.
    const job = await send(endpoint + "/jobs?run=" + run, {
      ...c,
      compare: false,
    });
    await openJob(job.id);
    if (!run && !error.value) notify("已保存至历史任务");
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
}
async function showHistory() {
  try {
    jobs.value = await api<Job[]>(endpoint + "/jobs");
    history.value?.showModal();
  } catch (e) {
    notify((e as Error).message, true);
  }
}
async function deleteJob(job: Job) {
  if (!confirm("确定删除「" + job.title + "」的这条记录及其结果？")) return;
  try {
    await api(endpoint + "/jobs/" + job.id, { method: "DELETE" });
    jobs.value = jobs.value.filter((j) => j.id !== job.id);
    if (current.value?.id === job.id) {
      current.value = undefined;
      saved.value = "";
      tab.value = "数据预览";
    }
  } catch (e) {
    window.alert((e as Error).message);
  }
}
function restore(id: string) {
  if (!canReplace()) return;
  history.value?.close();
  current.value = undefined;
  busy.value = true;
  openJob(id).finally(() => {
    busy.value = false;
  });
}
onMounted(loadExample);
</script>

<template>
  <div class="ml-workspace">
    <div class="ml-top">
      <div>
        <h1>在线机器学习</h1>
        <p>材料性能预测 / 回归分析</p>
      </div>
      <input
        aria-label="工作流名称"
        v-model="config.title"
        maxlength="80"
        :disabled="busy || running"
      />
      <div class="ml-actions">
        <button
          class="ml-btn"
          :disabled="busy"
          @click="canReplace() && reset()"
        >
          新建
        </button>
        <button class="ml-btn" :disabled="busy" @click="loadExample">
          示例工作流
        </button>
        <button class="ml-btn" :disabled="busy" @click="showHistory">
          历史任务
        </button>
        <button class="ml-btn" :disabled="busy || running" @click="save(false)">
          保存
        </button>
        <button
          class="ml-btn primary"
          :disabled="busy || running"
          @click="save(true)"
        >
          {{ running ? "计算中…" : "▶ 一键运行" }}
        </button>
      </div>
    </div>
    <p v-if="error" class="ml-error" role="alert">{{ error }}</p>
    <div class="ml-board" :inert="busy || running">
      <aside class="ml-library">
        <h2>组件库</h2>
        <section v-for="group in groups" :key="group.name">
          <h3>{{ group.name }}</h3>
          <button
            v-for="id in group.steps"
            :key="id"
            :class="{ active: selected === id }"
            draggable="true"
            @dragstart="
              $event.dataTransfer?.setData('application/learning-step', id)
            "
            @click="add(id)"
          >
            <i>{{ steps.includes(id) ? "✓" : "＋" }}</i
            >{{ components[id] }}
          </button>
        </section>
      </aside>
      <div class="ml-center">
        <div class="ml-tools">
          <button @click="reconnect(true)">自动布局并连接</button
          ><button @click="fitCanvas">适应画布</button
          ><button aria-label="放大" @click="flow.zoomIn()">＋</button
          ><button aria-label="缩小" @click="flow.zoomOut()">－</button>
        </div>
        <div class="ml-canvas" @dragover.prevent @drop.prevent="dropStep">
          <VueFlow
            :nodes="nodes"
            :edges="edges"
            :min-zoom="0.28"
            :max-zoom="2"
            :delete-key-code="null"
            :nodes-connectable="true"
            @nodes-initialized="fitCanvas"
            @node-click="choose($event.node.id as Step)"
            @node-drag-stop="move"
            @connect="connect"
            @edge-double-click="
              config.links = config.links.filter(
                ([a, b]) =>
                  a !== $event.edge.source || b !== $event.edge.target,
              )
            "
          >
            <template #node-step="{ id, data: nodeData }">
              <div
                class="ml-node"
                :class="{
                  selected: selected === id,
                  output: outputs.includes(id as Step),
                  model: model === id,
                }"
              >
                <Handle
                  v-if="!sources.includes(id as Step)"
                  type="target"
                  :position="nodeData.input"
                />
                <b>{{ nodeData.label }}</b
                ><span>{{ summary[id as Step] }}</span>
                <Handle
                  v-if="!outputs.includes(id as Step)"
                  id="out"
                  type="source"
                  :position="nodeData.output"
                />
                <Handle
                  v-if="id === 'split'"
                  id="test"
                  type="source"
                  :position="Position.Bottom"
                />
              </div>
            </template>
          </VueFlow>
          <div v-if="!steps.length" class="ml-empty">
            点击或拖入左侧组件，开始构建工作流
          </div>
        </div>
        <div class="ml-help">
          拖动节点调整位置，拖动端口连接节点，双击连线可断开。每次使用一个数据源和一个回归模型。
        </div>
      </div>
      <aside class="ml-panel">
        <h2>参数设置</h2>
        <template v-if="selected">
          <div class="ml-inline">
            <b>{{ components[selected] }}</b
            ><button class="ml-remove" @click="remove(selected)">移除</button>
          </div>
          <TableImport v-if="selected === 'file'" @loaded="loadTable" />
          <p v-else-if="selected === 'sample'">
            120 组模拟钛合金成分与弹性模量数据，仅用于演示。
          </p>
          <template v-else-if="selected === 'drop'">
            <p>勾选需要排除的列</p>
            <label class="ml-check" v-for="h in data.headers" :key="h"
              ><input
                type="checkbox"
                v-model="config.excluded"
                :value="h"
                @change="updateFields"
              />{{ h }}</label
            >
          </template>
          <p v-else-if="selected === 'fill'">
            使用训练集每列的中位数填补缺失特征。目标值为空的行需先补全或移除。
          </p>
          <p v-else-if="selected === 'scale'">
            按训练集均值和标准差缩放特征。测试与预测时使用同一组参数。
          </p>
          <template v-else-if="selected === 'split'">
            <label
              >测试集占比（10–40%）<input
                type="number"
                min="10"
                max="40"
                v-model.number="config.test"
            /></label>
            <label
              >随机种子<input
                type="number"
                min="0"
                v-model.number="config.seed"
            /></label>
          </template>
          <template v-else-if="algorithms.includes(selected)">
            <label
              >目标列<select v-model="config.target" @change="updateFields">
                <option value="">请选择</option>
                <option v-for="h in columns" :key="h">{{ h }}</option>
              </select></label
            >
            <h3>输入特征 · {{ config.features.length }} 列</h3>
            <div class="ml-columns">
              <label
                v-for="h in columns.filter((x) => x !== config.target)"
                :key="h"
                class="ml-check"
                ><input
                  type="checkbox"
                  v-model="config.features"
                  :value="h"
                />{{ h }}</label
              >
            </div>
            <template v-if="selected === 'forest'">
              <label
                >树的数量（1–200）<input
                  type="number"
                  min="1"
                  max="200"
                  v-model.number="config.trees"
              /></label>
              <label
                >最大深度（1–30）<input
                  type="number"
                  min="1"
                  max="30"
                  v-model.number="config.depth"
              /></label>
            </template>
            <template v-if="selected === 'svr'">
              <label
                >惩罚系数 C<input
                  type="number"
                  step="0.1"
                  v-model.number="config.cost"
              /></label>
              <label
                >容忍误差 ε<input
                  type="number"
                  step="0.01"
                  v-model.number="config.epsilon"
              /></label>
            </template>
          </template>
          <label v-else-if="selected === 'cv'"
            >交叉验证折数（2–10）<input
              type="number"
              min="2"
              max="10"
              v-model.number="config.folds"
          /></label>
          <p v-else-if="selected === 'score'">
            在独立测试集上计算 R²、平均绝对误差和均方根误差。
          </p>
          <p v-else>运行完成后，在下方输入新样本或上传表格进行预测。</p>
        </template>
        <p v-else>选择画布中的节点查看参数。</p>
      </aside>
    </div>
    <section class="ml-bottom">
      <nav class="ml-tabs">
        <button
          v-for="name in ['数据预览', '执行日志', '评估报告', '新数据预测']"
          :key="name"
          :class="{ active: name === tab }"
          @click="tab = name"
        >
          {{ name }}
        </button>
      </nav>
      <div class="ml-content">
        <template v-if="tab === '数据预览'">
          <template v-if="data.rows.length">
            <div class="ml-inline">
              <strong>{{ config.filename }}</strong
              ><span
                >{{ data.rows.length }} 行 · {{ data.headers.length }} 列 ·
                预览前 20 行</span
              >
              <button
                class="ml-btn"
                v-if="steps.includes('sample')"
                @click="
                  downloadCsv('钛合金模拟数据', [data.headers, ...data.rows])
                "
              >
                下载示例
              </button>
            </div>
            <div class="ml-scroll">
              <table>
                <thead>
                  <tr>
                    <th v-for="h in data.headers" :key="h">
                      {{ h }}
                      {{
                        config.excluded.includes(h)
                          ? "（排除）"
                          : config.target === h
                            ? "（目标）"
                            : ""
                      }}
                    </th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="(row, i) in data.rows.slice(0, 20)" :key="i">
                    <td v-for="(v, j) in row" :key="j">{{ v || "—" }}</td>
                  </tr>
                </tbody>
              </table>
            </div>
          </template>
          <p v-else>请从组件库选择示例数据或导入表格。</p>
        </template>
        <template v-else-if="tab === '执行日志'">
          <p v-if="current" role="status">
            {{ new Date(current.created_at).toLocaleString() }} ·
            {{ current.title }} · {{ statuses[current.status] }}
            {{ current.error_message }}
          </p>
          <p v-else>配置完成后点击「一键运行」，可在历史任务中查看进度。</p>
          <p v-if="result">
            已完成 {{ result.trainSize }} 条训练样本和
            {{ result.testSize }} 条测试样本的计算。
          </p>
        </template>
        <p v-else-if="!result">
          {{
            running
              ? "正在运行，请稍候…"
              : "请先运行当前工作流，或在历史任务中打开已完成的记录。"
          }}
        </p>
        <ModelResults
          v-if="result && current"
          :key="current.id"
          :result="result"
          :job-id="current.id"
          :config="config"
          :tab="tab"
        />
      </div>
    </section>
    <dialog ref="history" class="ml-dialog">
      <div class="ml-inline">
        <h2>历史任务</h2>
        <button class="ml-btn" @click="history?.close()">关闭</button>
      </div>
      <p>
        每次保存或运行都会生成独立记录，仅本人可见。记录保留 30 天，上限 100
        条。
      </p>
      <p v-if="!jobs.length">暂无记录</p>
      <div v-for="job in jobs" :key="job.id" class="ml-job">
        <span
          ><b>{{ job.title }}</b
          ><small>{{ new Date(job.created_at).toLocaleString() }}</small></span
        >
        <span>{{ statuses[job.status] }}</span>
        <button class="ml-btn" @click="restore(job.id)">打开</button>
        <button
          class="ml-remove"
          :disabled="['running', 'queued'].includes(job.status)"
          @click="deleteJob(job)"
        >
          删除
        </button>
      </div>
    </dialog>
  </div>
</template>
