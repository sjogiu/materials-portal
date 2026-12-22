<script setup lang="ts">
import { computed, ref, watch, onBeforeUnmount } from "vue";
import { notify, send } from "../api";
import { correlations, profile } from "./quality";
import TableImport from "./TableImport.vue";
import {
  components,
  downloadCsv,
  endpoint,
  type Config,
  type Table,
  type Result,
} from "./workflow";
const props = defineProps<{
  jobId: string;
  config: Config;
  result: Result;
  tab: string;
}>();
const range = computed(() => {
  const values = props.result.points.flatMap((row) => row.slice(1));
  const min = Math.min(...values),
    max = Math.max(...values);
  return { min, max, span: max - min || 1 };
});
const scale = (v: number) => ((v - range.value.min) / range.value.span) * 200;

const fields = computed(() => {
  const stats = profile(props.config.table);
  return props.config.features.map((name) =>
    stats.find((x) => x.name === name)!,
  );
});
const relation = computed(() =>
  correlations(props.config.table, props.config.features, props.config.target),
);
const errors = computed(() => {
  const residual = props.result.points.map(([, v, p]) => v - p);
  const max = Math.max(0.000001, ...residual.map(Math.abs));
  const bins = Array(12).fill(0);
  residual.forEach((v) => bins[Math.min(11, Math.floor((v / max + 1) * 6))]++);
  return { max, bins, peak: Math.max(...bins) };
});
const input = ref<string[]>(
  fields.value.map((x) => String(+((x.max + x.min) / 2).toPrecision(6))),
);
const balance =
  props.config.steps.includes("sample") &&
  props.config.features.length === 4 &&
  ["Ti (%)", "Nb (%)", "Zr (%)", "Ta (%)"].every((h) =>
    props.config.features.includes(h),
  );
const ti = props.config.features.indexOf("Ti (%)");
const warning = computed(() =>
  fields.value
    .filter((x, i) => +input.value[i] < x.min || +input.value[i] > x.max)
    .map((x) => x.name)
    .join("、"),
);
function normalize() {
  if (balance)
    input.value[ti] = String(
      +(
        100 -
        input.value.reduce((sum, v, i) => sum + (i === ti ? 0 : Number(v)), 0)
      ).toFixed(6),
    );
}
normalize();
const printReport = () => window.print();
let timer: number | undefined;
let revision = 0;
watch(
  input,
  () => {
    revision++;
    predictions.value = undefined;
    clearTimeout(timer);
    normalize();
    if (
      input.value.every((v) => String(v).length && Number.isFinite(+v)) &&
      (!balance || input.value.every((v) => +v >= 0 && +v <= 100))
    ) {
      timer = window.setTimeout(() => {
        if (!pending.value)
          predict({
            headers: props.config.features,
            rows: [input.value.map(String)],
          });
      }, 800);
    }
  },
  { deep: true },
);
onBeforeUnmount(() => clearTimeout(timer));

const pending = ref(false);
const predictions = ref<Table>();
async function predict(table: Table) {
  clearTimeout(timer);
  if (pending.value) return;
  const request = ++revision;
  const rows = table.rows.map((row) => [...row]);
  pending.value = true;
  predictions.value = undefined;
  try {
    const { values } = (await send(
      endpoint + "/jobs/" + props.jobId + "/predict",
      table,
    )) as { values: number[] };
    if (request !== revision) return;
    predictions.value = {
      headers: [...table.headers, "预测 " + props.config.target],
      rows: rows.map((row, i) => [...row, String(values[i])]),
    };
  } catch (e) {
    notify((e as Error).message, true);
  } finally {
    pending.value = false;
  }
}
function exportScores() {
  downloadCsv("测试集评估", [
    ["数据行（含表头）", "真实值", "预测值", "残差"],
    ...props.result.points.map(([i, y, p]) => [i, y, p, y - p]),
  ]);
}
</script>
<template>
  <section v-if="tab === '评估报告'">
    <div class="ml-inline">
      <strong>{{ config.target }} · 独立测试集</strong
      ><span
        >训练 {{ result.trainSize }} 行 / 测试 {{ result.testSize }} 行</span
      ><button class="ml-btn" @click="exportScores">下载评估明细</button>
    </div>
    <p v-if="result.doiSplit">
      按文献 DOI 分组 · 训练 {{ result.doiSplit.trainGroups }} 篇 · 测试
      {{ result.doiSplit.testGroups }} 篇 · 重叠
      {{ result.doiSplit.overlap }} 篇 · 排除无效或缺失 DOI
      {{ result.doiSplit.excludedRows }} 行
    </p>
    <div class="insights" v-if="result.comparison?.length">
      <div>
        <h3>{{ config.compare ? "推荐模型" : "选定模型" }}</h3>
        <h2>{{ components[result.winner!] }}</h2>
        <p>按训练折平均 MAE 从低到高排列。独立测试集只评估选定模型。</p>
        <button class="ml-btn" @click="printReport">打印 / 保存报告</button>
      </div>
      <div>
        <strong>交叉验证 · 误差越低越好</strong>
        <div v-for="item in result.comparison" class="ranking" :key="item.name">
          <b>{{ components[item.name] }}</b
          ><progress
            :value="item.mae"
            :max="Math.max(...result.comparison.map((x) => x.mae)) || 1"
          /><span
            >MAE {{ item.mae.toFixed(3) }} · RMSE
            {{ item.rmse.toFixed(3) }}</span
          >
        </div>
      </div>
    </div>
    <div class="ml-report">
      <div class="ml-metrics">
        <div
          v-for="(value, label) in {
            'R²': result.r2,
            MAE: result.mae,
            RMSE: result.rmse,
          }"
          :key="label"
        >
          {{ label }}<b>{{ value.toFixed(4) }}</b>
        </div>
        <p v-if="result.cvMae">
          {{ result.cvMae.length }} 折交叉验证 · 平均 MAE
          {{
            (
              result.cvMae.reduce((a, b) => a + b, 0) / result.cvMae.length
            ).toFixed(4)
          }}
        </p>
        <div v-if="result.importance" class="ml-importance">
          <strong>特征重要性</strong>
          <label v-for="(weight, i) in result.importance" :key="i"
            >{{ config.features[i] }}<progress :value="weight" max="1" />{{
              (weight * 100).toFixed(1)
            }}%</label
          >
        </div>
      </div>
      <svg viewBox="0 0 310 270" role="img" aria-label="真实值与预测值散点图">
        <path d="M55 20V220H255" fill="none" stroke="#9db2c9" />
        <path d="M55 220L255 20" stroke="#ed9236" stroke-dasharray="5 4" />
        <circle
          v-for="[i, y, p] in result.points"
          :key="i"
          :cx="55 + scale(y)"
          :cy="220 - scale(p)"
          r="3.5"
          fill="#156ac0"
          opacity=".7"
        >
          <title>
            第 {{ i }} 行，真实值 {{ y }}，预测值 {{ p.toFixed(4) }}
          </title>
        </circle>
        <g fill="#50677d" font-size="11" text-anchor="middle">
          <text x="155" y="256">真实值</text>
          <text x="26" y="124">预测值</text>
          <text
            v-for="v in [range.min, range.max]"
            :key="v"
            :x="55 + scale(v)"
            y="236"
          >
            {{ +v.toPrecision(4) }}
          </text>
          <text x="30" y="24">{{ +range.max.toPrecision(4) }}</text>
          <text x="30" y="220">{{ +range.min.toPrecision(4) }}</text>
        </g>
      </svg>
    </div>

    <div class="insights">
      <div>
        <strong>残差分布 · 真实值减预测值</strong>
        <div class="hist">
          <i
            v-for="(n, i) in errors.bins"
            :key="i"
            :style="{ height: (n / errors.peak) * 100 + '%' }"
            :title="n + ' 条'"
            >{{ n || "" }}</i
          >
        </div>
        <div class="ml-inline">
          <span>−{{ errors.max.toPrecision(3) }}</span
          ><span>0</span><span>+{{ errors.max.toPrecision(3) }}</span>
        </div>
      </div>
      <div>
        <strong>特征与目标的相关性 · Pearson</strong>
        <div class="ranking" v-for="x in relation" :key="x.name">
          {{ x.name
          }}<progress
            :class="{ negative: (x.value || 0) < 0 }"
            max="1"
            :value="Math.abs(x.value || 0)"
          />{{ x.value?.toFixed(3) ?? "无变化" }}
        </div>
        <p>按完整数值对计算，相关性不代表因果关系。</p>
      </div>
    </div>
  </section>
  <section v-else-if="tab === '新数据预测'">
    <div class="ml-predict">
      <form
        @submit.prevent="
          predict({ headers: config.features, rows: [input.map(String)] })
        "
      >
        <strong>单条预测 · {{ config.target }}</strong>
        <p v-if="balance">Ti 自动补足至 100%，请调节其余三项成分。</p>
        <div class="ml-fields">
          <label v-for="(name, i) in config.features" :key="name"
            >{{ name
            }}<input
              type="range"
              step="any"
              :min="fields[i].min"
              :max="fields[i].max"
              :value="input[i]"
              :aria-label="name + ' 滑块'"
              :disabled="pending || (balance && i === ti)"
              @input="
                input[i] = String(
                  +(+($event.target as HTMLInputElement).value).toPrecision(5),
                )
              " />
            <input
              v-model="input[i]"
              type="number"
              step="any"
              :disabled="pending"
              :readonly="balance && i === ti"
              :min="balance ? 0 : undefined"
              :max="balance ? 100 : undefined"
              inputmode="decimal"
              required
          /></label>
        </div>
        <p v-if="warning" class="ml-error">
          超出样本范围 · {{ warning }}，外推结果可能不可靠。
        </p>
        <p v-if="balance && input.some((v) => +v < 0 || +v > 100)">
          请检查各成分比例及合计值。
        </p>
        <button
          class="ml-btn primary"
          :disabled="
            pending || (balance && input.some((v) => +v < 0 || +v > 100))
          "
        >
          计算预测值
        </button>
        <output v-if="predictions?.rows.length === 1"
          >{{ config.target }} ≈
          {{ Number(predictions.rows[0].at(-1)).toPrecision(6) }}</output
        >
        <p>预测为模型估计，仅供研究参考，需实验验证。</p>
      </form>
      <div>
        <strong>批量预测</strong>
        <p>上传含全部特征列的表格，按列名匹配。请使用与训练数据相同的单位。</p>
        <TableImport v-if="!pending" @loaded="predict" />
      </div>
    </div>
    <p v-if="pending">正在预测…</p>
    <template v-if="predictions">
      <div class="ml-inline">
        <strong>预测结果 · 共 {{ predictions.rows.length }} 条</strong
        ><button
          class="ml-btn"
          @click="
            downloadCsv('预测结果', [predictions.headers, ...predictions.rows])
          "
        >
          下载全部预测结果
        </button>
      </div>
      <div class="ml-scroll">
        <table>
          <thead>
            <tr>
              <th v-for="(h, i) in predictions.headers" :key="i">{{ h }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(row, i) in predictions.rows.slice(0, 50)" :key="i">
              <td v-for="(v, j) in row" :key="j">{{ v }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
  </section>
</template>

<style scoped>
.insights {
  display: grid;
  grid-template-columns: 2fr 3fr;
  gap: 18px;
  margin: 22px 0;
}
.insights > div {
  padding: 18px;
  border-radius: 10px;
  background: #f4f8fb;
  overflow-wrap: anywhere;
}
.ranking {
  display: grid;
  grid-template-columns: minmax(68px, 1fr) 1.2fr auto;
  align-items: center;
  gap: 12px;
  font-size: 13px;
  margin: 12px 0;
}
progress {
  width: 100%;
  accent-color: #0c9385;
}
.negative {
  accent-color: #cb7826;
}
.hist {
  height: 120px;
  display: flex;
  gap: 3px;
  align-items: end;
  margin-top: 24px;
  border-bottom: 1px solid #9cb1c4;
}
.hist i {
  flex: 1;
  background: #528dc8;
  color: #132c4d;
  line-height: 1;
  font-size: 12px;
  text-align: center;
  border-radius: 3px 3px 0 0;
}
.ml-fields input[type="range"] {
  padding: 0;
  accent-color: #168579;
  width: 100%;
}
output {
  display: block;
  padding: 16px;
  background: #e4f6f3;
  color: #04685e;
  margin: 12px 0;
  font-size: 19px;
}
@media (max-width: 780px) {
  .insights {
    grid-template-columns: 1fr;
  }
  .ranking {
    grid-template-columns: 1fr 1fr;
  }
  .ranking span {
    grid-column: 1/-1;
  }
}
</style>
