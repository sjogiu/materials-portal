<script setup lang="ts">
import {
  ref,
  shallowRef,
  computed,
  watch,
  onBeforeUnmount,
  onMounted,
  defineAsyncComponent,
} from "vue";
import { useRoute, useRouter } from "vue-router";
import { api, send, notify } from "../api";
import {
  components,
  defaults,
  algorithms,
  connections,
  layout,
  validate,
  endpoint,
  statuses,
  type Config,
  type Table,
  type Detail,
  type Job,
  type Step,
} from "../learning/workflow";
import { clean, profile, missing, related } from "../learning/quality";
import PrepareDataset from "../learning/PrepareDataset.vue";
import { identifier, methods, type Draft } from "../learning/prepare";
import TableImport from "../learning/TableImport.vue";
import ModelResults from "../learning/ModelResults.vue";
import PlatformImport from "../learning/PlatformImport.vue";
const initialDataset = ref("");
import "../styles/learning.css";
import "../styles/studio.css";
const Canvas = defineAsyncComponent(() => import("./Learning.vue"));
const route = useRoute(),
  router = useRouter();
const stage = ref(0),
  source = ref("平台数据集"),
  busy = ref(false),
  error = ref(""),
  jobs = ref<Job[]>([]),
  job = ref<Detail>();
const config = ref<Config>(defaults()),
  unique = ref(true),
  dropMissing = ref(false),
  fill = ref(true),
  scale = ref(true),
  model = ref<Step>("forest");
const steps = [
  "选择数据",
  "解析字段",
  "质量诊断",
  "定义任务",
  "智能建模",
  "分析报告",
];
const draft = shallowRef<Draft>();
const excluded = ref<number[]>([]);
const inspect = ref("");
const outlierPage = ref(0);
watch(inspect, () => (outlierPage.value = 0));
function preview(data: Draft) {
  config.value = defaults();
  draft.value = data;
  go(2);
}
function local(data: Table, name: string) {
  preview({
    source: { title: name },
    paths: data.headers.map((h) => [h]),
    rows: data.rows.map((row) => Object.fromEntries(row.entries())),
    skipped: {},
  });
}
function accept(data: Table, plan: Config["preparation"]) {
  const d = draft.value!;
  load(
    data,
    d.source.title,
    source.value === "示例数据" ? "sample" : "file",
    "id" in d.source ? d.source : undefined,
  );
  config.value.preparation = plan;
  if (plan?.repeats && doiColumns.value.length === 1)
    config.value.doiColumn = doiColumns.value[0];
  go(3);
}
const table = computed(() => config.value.table);
const doiColumns = computed(() =>
  table.value.headers.filter((h) => /doi/i.test(h)),
);
const suspects = computed(() => {
  const i = table.value.headers.indexOf(inspect.value);
  const f = stats.value[i];
  return !f?.numeric
    ? []
    : table.value.rows.flatMap((r, j) =>
        !missing(r[i]) && (+r[i] < f.low || +r[i] > f.high)
          ? [{ j, v: r[i] }]
          : [],
      );
});
const stats = computed(() => profile(table.value));
const targets = computed(() =>
  stats.value.filter(
    (x) => x.numeric && x.min !== x.max && !identifier(x.name),
  ),
);
const usable = computed(() =>
  targets.value.filter((x) => x.name !== config.value.target),
);
const quality = computed(() =>
  clean(
    table.value,
    config.value.target,
    stage.value !== 3 && dropMissing.value,
    unique.value,
    new Set(excluded.value),
  ),
);
const duplicateCount = computed(
  () => clean(table.value, "", false, true).removedDuplicates,
);
const targetMissing = computed(
  () => stats.value.find((x) => x.name === config.value.target)?.empty || 0,
);
const highlyRelated = computed(() =>
  related(quality.value.table, config.value.features),
);
function recommend() {
  dropMissing.value = true;
  fill.value = true;
  scale.value = true;
  unique.value = false;
}
const running = computed(
  () => job.value && ["queued", "running"].includes(job.value.status),
);
const report = ref("评估报告");
let timer: number | undefined,
  epoch = 0;
function go(n: number) {
  stage.value = n;
  error.value = "";
  window.scrollTo({ top: 0, behavior: "instant" });
}
function cancel() {
  clearTimeout(timer);
  epoch++;
  busy.value = false;
}
onBeforeUnmount(cancel);
let refresh = 0;
async function history() {
  const ticket = ++refresh;
  jobs.value = [];
  try {
    const list = await api<Job[]>(endpoint + "/jobs");
    if (ticket === refresh) jobs.value = list;
  } catch (e) {
    notify((e as Error).message, true);
  }
}
function home() {
  cancel();
  job.value = undefined;
  draft.value = undefined;
  go(0);
  history();
  if (route.query.dataset) router.replace("/learning");
}
function start(name = "平台数据集") {
  draft.value = undefined;
  initialDataset.value = "";
  cancel();
  job.value = undefined;
  config.value = defaults();
  source.value = name;
  go(1);
}
function load(
  data: Table,
  name: string,
  kind: "file" | "sample" = "file",
  origin?: Config["source"],
) {
  config.value = {
    ...defaults(),
    compare: true,
    title: name.slice(0, 70) + " · 性能预测",
    table: data,
    filename: name,
    source: origin,
    steps: [kind],
  };
  const ranked = [...targets.value].sort((a, b) => a.empty - b.empty);
  config.value.target = (origin ? ranked[0] : targets.value.at(-1))?.name || "";
  config.value.features = (
    origin ? ranked.filter((x) => x.name !== config.value.target) : usable.value
  )
    .filter((x) => !/^(编号|id|序号)$/i.test(x.name))
    .map((x) => x.name)
    .slice(0, origin ? 3 : 30);
  excluded.value = [];
  inspect.value = "";
  unique.value = false;
  dropMissing.value = !!origin;
  fill.value = true;
  scale.value = true;
  model.value = "forest";
}
async function pick() {
  const token = ++epoch;
  busy.value = true;
  error.value = "";
  try {
    const data = await api<Table>(endpoint + "/sample");
    if (epoch === token) local(data, "钛合金模拟数据");
  } catch (e) {
    if (epoch === token) error.value = (e as Error).message;
  } finally {
    if (epoch === token) busy.value = false;
  }
}
function setup() {
  const c = config.value;
  if (!targets.value.some((x) => x.name === c.target) || !c.features.length)
    return (error.value = "请选择一个数值目标和至少一个不同的特征");
  if (c.features.length > 30) return (error.value = "输入特征不能超过 30 个");
  if (targetMissing.value && !dropMissing.value)
    return (error.value = "请先勾选移除目标缺失行");
  if (
    !fill.value &&
    quality.value.table.rows.some((r) =>
      c.features.some((f) => missing(r[c.table.headers.indexOf(f)])),
    )
  )
    return (error.value = "特征有缺失值，请开启中位数填补");
  if (
    new Set(
      quality.value.table.rows.map((r) =>
        Number(r[c.table.headers.indexOf(c.target)]),
      ),
    ).size < 2
  )
    return (error.value = "清洗后目标值无变化，请检查选择和排除项");
  if (quality.value.table.rows.length < 10)
    return (error.value = "清洗后至少需 10 行数据");
  go(5);
}
function snapshot() {
  const c = config.value;
  const steps: Step[] = [c.steps.includes("sample") ? "sample" : "file"];
  if (fill.value) steps.push("fill");
  if (scale.value) steps.push("scale");
  steps.push(
    "split",
    c.compare ? "forest" : model.value,
    "score",
    "cv",
    "apply",
  );
  const result: Config = {
    ...c,
    ...quality.value,
    cleaning: [
      ...(c.cleaning || []),
      {
        rowsBefore: c.table.rows.length,
        rowsAfter: quality.value.table.rows.length,
        duplicates: unique.value,
        missingTarget: dropMissing.value,
        removed: excluded.value.map((i) => i + 1),
        fill: fill.value,
        scale: scale.value,
      },
    ],
    removedDuplicates:
      (c.removedDuplicates || 0) + quality.value.removedDuplicates,
    removedTargets: (c.removedTargets || 0) + quality.value.removedTargets,
    steps,
    links: connections(steps),
    positions: layout(steps),
    excluded: [],
  };
  if (!steps.includes("forest") || c.compare) {
    result.trees = 100;
    result.depth = 8;
  }
  if (!steps.includes("svr") || c.compare) {
    result.cost = 10;
    result.epsilon = 0.1;
  }
  return result;
}
async function save(run: boolean) {
  const c = snapshot();
  error.value = validate(c);
  if (new TextEncoder().encode(JSON.stringify(c)).length > 3000000)
    error.value = "任务超过 3 MB，请返回减少字段";
  if (error.value) return;
  if (
    !c.doiColumn &&
    (Math.ceil((c.table.rows.length * c.test) / 100) < 2 ||
      Math.floor((c.table.rows.length * (100 - c.test)) / 100) < 2 * c.folds)
  )
    return (error.value =
      "测试集至少 2 行，训练集每折至少 2 行，请调整比例或折数");
  const token = ++epoch;
  busy.value = true;
  try {
    const { id } = await send(endpoint + "/jobs?run=" + run, c);
    if (token !== epoch) return;
    if (run) await open(id);
    else {
      notify("实验草稿已保存");
      history();
    }
  } catch (e) {
    if (token === epoch) error.value = (e as Error).message;
  } finally {
    if (token === epoch) busy.value = false;
  }
}
async function open(id: string, poll = false) {
  cancel();
  const token = epoch;
  busy.value = true;
  try {
    if (poll) {
      const list = await api<Job[]>(endpoint + "/jobs");
      if (token !== epoch) return;
      const status = list.find((x) => x.id === id)?.status;
      if (job.value && status && ["queued", "running"].includes(status)) {
        job.value.status = status;
        timer = window.setTimeout(() => open(id, true), 2000);
        return;
      }
    }
    const j = await api<Detail>(endpoint + "/jobs/" + id);
    if (token !== epoch) return;
    job.value = j;
    const c = structuredClone(j.config);
    if (!c.table || !Array.isArray(c.steps)) throw Error("任务格式异常");
    draft.value = undefined;
    excluded.value = [];
    inspect.value = "";
    config.value = c;
    fill.value = c.steps.includes("fill");
    scale.value = c.steps.includes("scale");
    unique.value = false;
    dropMissing.value = false;
    model.value = c.steps.find((x) => algorithms.includes(x)) || "forest";
    report.value = "评估报告";
    if (j.status === "draft") {
      go(4);
      return;
    }
    go(6);
    if (running.value) timer = window.setTimeout(() => open(id, true), 2000);
    if (j.error_message) error.value = j.error_message;
  } catch (e) {
    if (token === epoch) {
      job.value = undefined;
      error.value = (e as Error).message + "，请从我的实验重新打开";
    }
  } finally {
    if (token === epoch) busy.value = false;
  }
}
async function remove(item: Job) {
  if (!confirm("删除实验及其模型？")) return;
  try {
    await api(endpoint + "/jobs/" + item.id, { method: "DELETE" });
    await history();
  } catch (e) {
    notify((e as Error).message, true);
  }
}
function enter() {
  const id = String(
    route.query.dataset || sessionStorage.getItem("learning.dataset") || "",
  );
  sessionStorage.removeItem("learning.dataset");
  if (/^[0-9]{1,24}$/.test(id)) {
    start();
    initialDataset.value = id;
  } else history();
}
onMounted(enter);
watch(
  () => route.query.dataset,
  () => {
    if (route.query.dataset) enter();
  },
);
</script>
<template>
  <template v-if="route.query.mode === 'canvas'">
    <div class="container">
      <RouterLink class="btn" to="/learning">← 返回分析工作台</RouterLink>
    </div>
    <Canvas />
  </template>
  <div v-else class="ml-workspace studio">
    <header class="st-head">
      <button @click="home">材料智能分析</button
      ><RouterLink to="/learning?mode=canvas">高级工作流 ↗</RouterLink>
    </header>
    <p v-if="error" class="ml-error" role="alert">{{ error }}</p>
    <template v-if="!stage">
      <section class="st-hero">
        <div>
          <small>BIOMATERIALS / 数据实验室</small>
          <h1>从材料成分到性能预测</h1>
          <p>选择实验数据，比较三种回归模型，探索材料性能的变化。</p>
          <button class="ml-btn" @click="start()">选择平台数据集 →</button>
          <button @click="start('本地上传')">本地上传</button>
        </div>
        <svg viewBox="0 0 340 156" fill="none" aria-hidden="true">
          <path
            d="M12 133H330M12 85H330M12 37H330"
            stroke="#7fb4db"
            opacity=".35"
            stroke-dasharray="4 6"
          />
          <path
            d="M16 132Q123 28 195 74T329 15"
            stroke="#74ddd5"
            stroke-width="3"
          />
          <circle
            v-for="i in 34"
            :key="i"
            :cx="i * 9 + 10"
            :cy="132 - i * 3.1 - 40 * Math.sin(i / 5) + 18 * Math.cos(i * 23)"
            :r="(i % 3) + 2"
            fill="#bdeaff"
          />
        </svg>
      </section>
      <div class="st-actions">
        <button @click="start()">
          <b>01　新建性能预测</b><span>检索平台资源或上传表格</span></button
        ><button
          @click="
            start('示例数据');
            pick();
          "
        >
          <b>02　钛合金示例</b><span>120 组模拟成分与弹性模量</span></button
        ><button @click="go(7)">
          <b>03　我的实验 · {{ jobs.length }}</b
          ><span>恢复草稿、查看报告或预测</span>
        </button>
      </div>
    </template>
    <section class="sheet" v-if="!stage || stage === 7">
      <div class="ml-inline">
        <h2>{{ stage ? "我的实验" : "最近实验" }}</h2>
        <button class="ml-btn" @click="stage ? history() : go(7)">
          {{ stage ? "刷新" : "查看全部 →" }}
        </button>
      </div>
      <p>每次保存和训练均生成个人快照，保留 30 天，最多 100 条。</p>
      <p v-if="!jobs.length">暂时没有实验，可从钛合金示例开始。</p>
      <div
        class="ml-job"
        v-for="j in jobs.slice(0, stage ? 100 : 5)"
        :key="j.id"
      >
        <span
          ><b>{{ j.title }}</b
          ><small>{{ new Date(j.created_at).toLocaleString() }}</small></span
        >{{ statuses[j.status] }}
        <button class="ml-btn" @click="open(j.id)">打开</button
        ><button
          class="ml-remove"
          :disabled="['queued', 'running'].includes(j.status)"
          @click="remove(j)"
        >
          删除
        </button>
      </div>
    </section>
    <template v-else>
      <ol>
        <li
          v-for="(label, i) in steps"
          :key="label"
          :class="{ active: stage === i + 1, done: stage > i + 1 }"
        >
          {{ i + 1 }}　{{ label }}
        </li>
      </ol>
      <section class="sheet">
        <template v-if="stage === 1">
          <h2>选择数据来源</h2>
          <nav class="ml-tabs">
            <button
              v-for="s in ['平台数据集', '本地上传', '示例数据']"
              :key="s"
              :disabled="busy"
              :class="{ active: s === source }"
              @click="
                source = s;
                initialDataset = '';
                error = '';
              "
            >
              {{ s }}
            </button>
          </nav>
          <p v-if="busy" role="status">正在读取数据…</p>
          <PlatformImport
            v-else-if="source === '平台数据集'"
            :key="initialDataset"
            :initial="initialDataset"
            @preview="preview"
          />
          <TableImport v-else-if="source === '本地上传'" @loaded="local" />
          <div v-else>
            <p>钛合金示例 · 120 行模拟数据，仅用于演示。</p>
            <button class="ml-btn primary" @click="pick()">使用示例</button>
          </div>
        </template>
        <PrepareDataset
          v-else-if="stage === 2 && draft"
          :draft="draft"
          :previous="config.preparation"
          @back="
            initialDataset = '';
            draft = undefined;
            go(1);
          "
          @confirm="accept"
        />
        <template v-else>
          <div class="ml-inline">
            <strong>{{ config.filename }}</strong
            ><span
              >{{ table.rows.length }} 行 · {{ table.headers.length }} 列</span
            >
          </div>
          <p v-if="config.source">
            数据集 {{ config.source.id }} · 版本
            {{ config.source.version || "未标注" }} ·
            {{ new Date(config.source.importedAt).toLocaleString() }}
          </p>
          <details v-if="config.preparation">
            <summary>
              处理记录 · 原始 {{ config.preparation.originalRows }} 行 ×
              {{ config.preparation.originalColumns }} 列 → 解析后
              {{ config.preparation.outputRows }} 行 ×
              {{ table.headers.length }} 列
            </summary>
            <p v-for="(v, k) in config.preparation.skipped" :key="k">
              {{ k }} · {{ v }} 次
            </p>
            <div class="ml-scroll" style="max-height: 300px; overflow: auto">
              <table>
                <thead>
                  <tr>
                    <th>字段路径</th>
                    <th>方式</th>
                    <th>输出列</th>
                  </tr>
                </thead>
                <tbody>
                  <tr v-for="p in config.preparation.plan" :key="p.field">
                    <td>{{ p.path.join(" / ") }}</td>
                    <td>{{ methods[p.mode] }}</td>
                    <td>{{ p.columns.join("，") }}</td>
                  </tr>
                  <tr
                    v-for="(p, i) in config.preparation.ignored"
                    :key="'skip' + i"
                  >
                    <td>{{ p.join(" / ") }}</td>
                    <td>忽略</td>
                    <td>—</td>
                  </tr>
                </tbody>
              </table>
            </div>
            <p v-for="(a, i) in config.cleaning" :key="i">
              {{ a.rowsBefore }} → {{ a.rowsAfter }} 行 ·
              {{ a.duplicates ? "去重" : "保留重复" }} ·
              {{ a.missingTarget ? "排除目标缺失" : "保留目标缺失" }} ·
              {{ a.fill ? "训练集填补" : "不填补" }} ·
              {{ a.scale ? "标准化" : "不标准化" }} · 手动排除行号
              {{ a.removed.join("、") || "无" }}
            </p>
          </details>
          <template v-if="stage === 3 || stage === 4">
            <div :class="{ 'st-cols': stage === 4 }">
              <div v-if="stage === 4">
                <h2>希望预测哪项材料性能？</h2>
                <label
                  >预测目标<select
                    v-model="config.target"
                    @change="
                      config.features = config.features.filter(
                        (f) => f !== config.target,
                      )
                    "
                  >
                    <option value="">选择数值目标</option>
                    <option v-for="x in targets" :key="x.name">
                      {{ x.name }}
                    </option>
                  </select></label
                >
                <h3>输入特征 · 已选 {{ config.features.length }} / 30</h3>
                <div class="st-fields">
                  <label v-for="x in usable" :key="x.name" class="ml-check"
                    ><input
                      type="checkbox"
                      v-model="config.features"
                      :value="x.name"
                    />{{ x.name }}</label
                  >
                </div>
                <p>
                  仅可选有变化的数值列。请排除编号、标识符和能直接推算目标值的字段。
                </p>
              </div>
              <div class="st-box">
                <h2>数据质量检查</h2>
                <p>
                  常量数值列
                  {{
                    stats.filter((f) => f.numeric && f.min === f.max).length
                  }}
                  个 · 疑似异常值
                  {{ stats.reduce((n, f) => n + f.unusual, 0) }} 个 · 已手动排除
                  {{ excluded.length }} 行
                </p>
                <p>
                  推荐排除目标缺失，按训练集填补并标准化。保留重复和疑似异常，供人工判断。
                </p>
                <button class="ml-btn" @click="recommend">应用推荐方案</button>
                <details :open="stage === 4">
                  <summary>自定义处理</summary>
                  <p>
                    缺失单元格 {{ stats.reduce((s, x) => s + x.empty, 0) }} 个 ·
                    重复 {{ duplicateCount }} 行
                  </p>
                  <label class="ml-check"
                    ><input
                      type="checkbox"
                      v-model="unique"
                    />移除完全重复的行</label
                  >
                  <label class="ml-check" v-if="stage !== 3 && targetMissing"
                    ><input
                      type="checkbox"
                      v-model="dropMissing"
                    />移除目标缺失行（{{ targetMissing }}）</label
                  >
                  <label class="ml-check"
                    ><input
                      type="checkbox"
                      v-model="fill"
                    />用训练集列中位数填补缺失特征</label
                  >
                  <label class="ml-check"
                    ><input type="checkbox" v-model="scale" />Z-Score
                    标准化</label
                  >
                </details>
                <p v-if="stage === 4 && highlyRelated.length">
                  高度相关特征（仅供检查） ·
                  {{ highlyRelated.slice(0, 5).join("；") }}，共
                  {{ highlyRelated.length }} 对
                </p>
                <b>清洗后 {{ quality.table.rows.length }} 行</b>
                <p v-if="stage === 3">
                  目标缺失行将在下一步选择预测目标后统计与处理。
                </p>
              </div>
            </div>
            <details v-if="stage === 3 && stats.some((x) => x.unusual)">
              <summary>逐条检查疑似异常值 · 可撤销排除</summary>
              <select v-model="inspect" aria-label="检查异常字段">
                <option value="">选择字段</option>
                <option
                  v-for="f in stats.filter((x) => x.unusual)"
                  :key="f.name"
                >
                  {{ f.name }}
                </option>
              </select>
              <label
                v-for="x in suspects.slice(
                  outlierPage * 20,
                  outlierPage * 20 + 20,
                )"
                :key="x.j"
                class="ml-check"
                ><input type="checkbox" :value="x.j" v-model="excluded" />排除第
                {{ x.j + 1 }} 行 · 值 {{ x.v }}</label
              >
              <button
                class="ml-btn"
                :disabled="!outlierPage"
                @click="outlierPage--"
              >
                上一页
              </button>
              <button
                class="ml-btn"
                :disabled="(outlierPage + 1) * 20 >= suspects.length"
                @click="outlierPage++"
              >
                下一页
              </button>
              <button class="ml-btn" @click="excluded = []">
                撤销全部手动排除
              </button>
            </details>
            <details :open="stage === 3">
              <summary>
                字段概览 · 异常值按 1.5 倍四分位距提示，不自动删除
              </summary>
              <div class="ml-scroll">
                <table>
                  <thead>
                    <tr>
                      <th>字段</th>
                      <th>类型</th>
                      <th>缺失</th>
                      <th>最小值</th>
                      <th>最大值</th>
                      <th>疑似异常</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr v-for="x in stats" :key="x.name">
                      <td>{{ x.name }}</td>
                      <td>{{ x.numeric ? "数值" : "非数值" }}</td>
                      <td>{{ x.empty }}</td>
                      <td>{{ x.numeric ? x.min : "—" }}</td>
                      <td>{{ x.numeric ? x.max : "—" }}</td>
                      <td>{{ x.unusual }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </details>
            <details>
              <summary>清洗后数据预览 · 前 20 行</summary>
              <div class="ml-scroll">
                <table>
                  <thead>
                    <tr>
                      <th v-for="h in table.headers" :key="h">{{ h }}</th>
                    </tr>
                  </thead>
                  <tbody>
                    <tr
                      v-for="(r, i) in quality.table.rows.slice(0, 20)"
                      :key="i"
                    >
                      <td v-for="(v, k) in r" :key="k">{{ v || "—" }}</td>
                    </tr>
                  </tbody>
                </table>
              </div>
            </details>
            <footer>
              <button
                class="ml-btn"
                @click="go(stage === 4 ? 3 : draft ? 2 : 1)"
              >
                上一步
              </button>
              <button v-if="stage === 3" class="ml-btn primary" @click="go(4)">
                下一步 · 定义任务 →</button
              ><button v-else class="ml-btn primary" @click="setup">
                下一步 · 智能建模 →
              </button>
            </footer>
          </template>
          <template v-if="stage === 5">
            <label
              >实验名称<input v-model="config.title" maxlength="80"
            /></label>
            <div class="st-cols">
              <button
                class="st-choice"
                :aria-pressed="!!config.compare"
                @click="config.compare = true"
              >
                <b>智能建模 · 推荐</b
                ><span
                  >同一组训练折比较线性回归、随机森林和支持向量回归，按平均 MAE
                  选择模型。</span
                >
              </button>
              <button
                class="st-choice"
                :aria-pressed="!config.compare"
                @click="config.compare = false"
              >
                <b>自定义建模</b
                ><span>手动选择一种算法，调整参数并单独评估。</span>
              </button>
            </div>
            <div v-if="!config.compare" class="st-fields">
              <label
                >模型<select v-model="model">
                  <option v-for="a in algorithms" :value="a" :key="a">
                    {{ components[a] }}
                  </option>
                </select></label
              >
              <template v-if="model === 'forest'"
                ><label
                  >树的数量<input
                    type="number"
                    v-model.number="config.trees" /></label
                ><label
                  >最大深度<input
                    type="number"
                    v-model.number="config.depth" /></label
              ></template>
              <template v-if="model === 'svr'"
                ><label
                  >惩罚系数 C<input
                    type="number"
                    v-model.number="config.cost" /></label
                ><label
                  >容忍误差 ε<input
                    type="number"
                    step=".01"
                    v-model.number="config.epsilon" /></label
              ></template>
            </div>
            <div class="st-fields" v-if="doiColumns.length">
              <label
                >划分方式<select v-model="config.doiColumn">
                  <option :value="undefined">按行随机划分</option>
                  <option v-for="h in doiColumns" :key="h" :value="h">
                    按文献 DOI 分组 · {{ h }}
                  </option>
                </select></label
              >
            </div>
            <p
              v-if="config.preparation?.repeats && !config.doiColumn"
              class="ml-error"
            >
              按行展开的数据存在同源记录，按行随机划分可能高估模型表现。
            </p>
            <p v-if="config.doiColumn">
              按文献数量划分，同一 DOI
              的记录始终在同一组。交叉验证也按文献分组。缺失或格式无效的 DOI
              将排除。
            </p>
            <div class="st-fields">
              <label
                >{{
                  config.doiColumn ? "测试文献" : "测试集"
                }}占比（10–40%）<input
                  type="number"
                  v-model.number="config.test"
                  min="10"
                  max="40" /></label
              ><label
                >折数（2–10）<input
                  type="number"
                  v-model.number="config.folds" /></label
              ><label
                >随机种子<input type="number" v-model.number="config.seed"
              /></label>
            </div>
            <p>
              目标 {{ config.target }} · {{ config.features.length }} 个特征 ·
              {{ quality.table.rows.length }} 行 · 留出 {{ config.test }}%{{
                config.doiColumn ? " 的文献" : " 的记录"
              }}
              用于最终评估
            </p>
            <footer>
              <button class="ml-btn" @click="go(4)">上一步</button
              ><button class="ml-btn" :disabled="busy" @click="save(false)">
                保存草稿</button
              ><button
                class="ml-btn primary"
                :disabled="busy"
                @click="save(true)"
              >
                开始训练
              </button>
            </footer></template
          >
          <template v-if="stage === 6 && job">
            <div class="ml-inline">
              <h2>{{ job.title }} · {{ statuses[job.status] }}</h2>
              <button v-if="!running" class="ml-btn" @click="go(4)">
                调整参数重新分析
              </button>
            </div>
            <template v-if="running"
              ><progress aria-label="正在计算"></progress>
              <p>可离开页面，稍后在我的实验中查看。</p></template
            >
            <template v-if="job.result">
              <p>
                目标 {{ config.target }} · 种子 {{ config.seed }} · 已移除重复
                {{ config.removedDuplicates || 0 }} 行、目标缺失
                {{ config.removedTargets || 0 }} 行
              </p>
              <nav class="ml-tabs">
                <button
                  v-for="s in ['评估报告', '新数据预测']"
                  :key="s"
                  @click="report = s"
                  :class="{ active: report === s }"
                >
                  {{ s }}
                </button>
              </nav>
              <ModelResults
                :key="job.id"
                :tab="report"
                :config="config"
                :job-id="job.id"
                :result="job.result"
              /> </template></template
        ></template></section
    ></template>
  </div>
</template>
