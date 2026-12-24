<script setup lang="ts">
import { ref, computed } from "vue";
import { describe, methods, prepare, type Draft, type Mode } from "./prepare";
import type { Table, Config } from "./workflow";
const props = defineProps<{ draft: Draft; previous?: Config["preparation"] }>();
const emit = defineEmits<{
  back: [];
  confirm: [table: Table, plan: NonNullable<Config["preparation"]>];
}>();
const fields = describe(props.draft);
const defaults = () => fields.map((f) => f.recommended);
const modes = ref<Mode[]>(defaults());
if (props.previous) {
  modes.value.fill("ignore");
  for (const item of props.previous.plan) modes.value[item.field] = item.mode;
}
const query = ref(""),
  filter = ref("全部"),
  aligned = ref(false);
const visible = computed(() =>
  fields.filter(
    (f) =>
      f.name.toLowerCase().includes(query.value.trim().toLowerCase()) &&
      (filter.value === "全部" ||
        (filter.value === "多值" && f.width) ||
        (filter.value === "待处理" && modes.value[f.i] === "pending") ||
        (filter.value === "已选" && modes.value[f.i] !== "ignore")),
  ),
);
const pending = computed(
  () => modes.value.filter((x) => x === "pending").length,
);
const series = computed(() => modes.value.includes("rows"));
const result = computed(() => {
  try {
    return {
      data: prepare(
        props.draft,
        fields,
        modes.value.map((x) => (x === "pending" ? "ignore" : x)),
      ),
    };
  } catch (e) {
    return { error: (e as Error).message };
  }
});
function confirm() {
  const value = result.value.data;
  if (!value || pending.value || (series.value && !aligned.value)) return;
  emit("confirm", value.table, value.preparation);
}
function select(action: string) {
  aligned.value = false;
  modes.value =
    action === "恢复推荐"
      ? defaults()
      : fields.map((f) =>
          action === "清空选择" || !["数值", "DOI"].includes(f.kind)
            ? "ignore"
            : f.width
              ? "pending"
              : "keep",
        );
}
</script>
<template>
  <section class="prepare">
    <h2>字段选择与结构解析</h2>
    <p>
      {{ draft.source.title }} · 原始 {{ draft.rows.length }} 行 ·
      {{ fields.length }} 个非空字段 ·
      {{ fields.filter((f) => f.width).length }} 个多值字段
    </p>
    <p v-for="(n, reason) in draft.skipped" :key="reason" class="notice">
      {{ reason }} · {{ n }} 次
    </p>
    <details v-if="draft.examples?.length">
      <summary>查看异常位置（最多 12 处）</summary>
      <p v-for="(x, i) in draft.examples" :key="i">{{ x }}</p>
    </details>
    <p>
      推荐保留普通字段，忽略附件和长文本。多值字段需手动选择。聚合只使用非缺失数值，展开时保留原位置。
    </p>
    <div class="toolbar">
      <button
        v-for="action in ['恢复推荐', '仅数值和 DOI', '清空选择']"
        :key="action"
        class="ml-btn"
        @click="select(action)"
      >
        {{ action }}
      </button>
      <input aria-label="搜索字段" v-model="query" placeholder="搜索字段名称" />
      <select v-model="filter" aria-label="筛选字段">
        <option v-for="s in ['全部', '多值', '待处理', '已选']" :key="s">
          {{ s }}
        </option>
      </select>
    </div>
    <div class="ml-scroll fields">
      <table>
        <thead>
          <tr>
            <th>原始字段</th>
            <th>类型</th>
            <th>缺失率</th>
            <th>原值示例</th>
            <th>处理方式</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="f in visible" :key="f.i">
            <td :title="JSON.stringify(f.path)">{{ f.name }}</td>
            <td>{{ f.kind }}{{ f.width ? " · 多值 ≤ " + f.width : "" }}</td>
            <td>{{ ((1 - f.count / draft.rows.length) * 100).toFixed(1) }}%</td>
            <td>{{ f.example || "—" }}</td>
            <td>
              <select
                :aria-label="f.name + '处理方式'"
                v-model="modes[f.i]"
                @change="aligned = false"
                :class="{ waiting: modes[f.i] === 'pending' }"
              >
                <option value="ignore">忽略</option>
                <option v-if="!f.width" value="keep">保留</option>
                <template v-else
                  ><option value="pending" disabled>请选择</option>
                  <option value="columns">按列展开</option>
                  <option value="rows">按行展开</option>
                  <template v-if="f.numeric && f.kind === '数值'"
                    ><option
                      v-for="m in ['mean', 'median', 'min', 'max'] as const"
                      :key="m"
                      :value="m"
                    >
                      {{ methods[m] }}
                    </option></template
                  ></template
                >
              </select>
            </td>
          </tr>
        </tbody>
      </table>
    </div>
    <p v-if="!visible.length">没有符合条件的字段。</p>
    <p v-if="pending" class="notice" role="status">
      还有 {{ pending }} 个多值字段待确认，以下预览暂不包含这些字段。
    </p>
    <label class="ml-check" v-if="series"
      ><input
        type="checkbox"
        v-model="aligned"
      />确认按位置对应同一实验，展开时复制普通字段。请按 DOI
      分组防止同源记录跨训练集与测试集。</label
    >
    <p v-if="result.error" role="alert" class="ml-error">{{ result.error }}</p>
    <template v-if="result.data">
      <h3>
        处理后 · {{ result.data.table.rows.length }} 行 ×
        {{ result.data.table.headers.length }} 列
      </h3>
      <div class="ml-scroll sample">
        <table>
          <thead>
            <tr>
              <th v-for="h in result.data.table.headers" :key="h">{{ h }}</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(r, i) in result.data.table.rows.slice(0, 10)" :key="i">
              <td v-for="(c, j) in r" :key="j">{{ c || "—" }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </template>
    <footer>
      <button class="ml-btn" @click="emit('back')">返回数据来源</button
      ><button
        class="ml-btn primary"
        :disabled="!result.data || !!pending || (series && !aligned)"
        @click="confirm"
      >
        确认导入并检查质量 →
      </button>
    </footer>
  </section>
</template>
<style scoped>
.toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 10px;
  margin: 16px 0;
}
.toolbar input {
  flex: 1;
  min-width: 150px;
}
.toolbar select,
.fields select {
  width: auto;
  min-width: 105px;
}
.prepare .ml-scroll {
  max-height: 380px;
  overflow: auto;
}
.prepare td,
.prepare th {
  white-space: normal;
  overflow-wrap: anywhere;
  min-width: 95px;
  max-width: 340px;
}
.fields td:first-child {
  min-width: 210px;
}
.prepare th {
  position: sticky;
  top: 0;
  background: #eef5fc;
  z-index: 1;
}
.notice,
.waiting {
  color: #9a5100;
}
</style>
