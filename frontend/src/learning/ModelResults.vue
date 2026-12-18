<script setup lang="ts">
import { computed, ref } from "vue";
import { notify, send } from "../api";
import TableImport from "./TableImport.vue";
import {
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
const input = ref<string[]>(props.config.features.map(() => ""));
const pending = ref(false);
const predictions = ref<Table>();
async function predict(table: Table) {
  if (pending.value) return;
  const rows = table.rows.map((row) => [...row]);
  pending.value = true;
  predictions.value = undefined;
  try {
    const { values } = (await send(
      endpoint + "/jobs/" + props.jobId + "/predict",
      table,
    )) as { values: number[] };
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
  </section>
  <section v-else-if="tab === '新数据预测'">
    <div class="ml-predict">
      <form
        @submit.prevent="predict({ headers: config.features, rows: [input] })"
      >
        <strong>单条预测 · {{ config.target }}</strong>
        <div class="ml-fields">
          <label v-for="(name, i) in config.features" :key="name"
            >{{ name
            }}<input
              v-model="input[i]"
              type="text"
              inputmode="decimal"
              required
          /></label>
        </div>
        <button class="ml-btn primary" :disabled="pending">计算预测值</button>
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
