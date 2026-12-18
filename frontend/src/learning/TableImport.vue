<script setup lang="ts">
import { ref } from "vue";
import { api, notify } from "../api";
import { endpoint, type Table } from "./workflow";
const emit = defineEmits<{ loaded: [table: Table, name: string] }>();
const file = ref<File>();
const sheets = ref<string[]>([]);
const sheet = ref(0);
const delimiter = ref("comma");
const pending = ref(false);
function selectFile(e: Event) {
  file.value = (e.target as HTMLInputElement).files?.[0];
  sheet.value = 0;
  sheets.value = [];
}
async function load() {
  if (!file.value || pending.value) return;
  if (file.value.size > 2000000) return notify("文件不能超过 2 MB", true);
  pending.value = true;
  const form = new FormData();
  form.append("file", file.value);
  try {
    const index = sheets.value.length ? sheet.value : -1;
    const data = await api<{ table?: Table; sheets: string[] }>(
      endpoint + "/import?sheet=" + index + "&delimiter=" + delimiter.value,
      { method: "POST", body: form },
    );
    sheets.value = data.sheets;
    if (!data.table) return;
    emit(
      "loaded",
      data.table,
      file.value.name +
        (sheets.value.length ? " · " + sheets.value[sheet.value] : ""),
    );
  } catch (e) {
    notify((e as Error).message, true);
  } finally {
    pending.value = false;
  }
}
</script>
<template>
  <fieldset class="ml-import" :disabled="pending">
    <input
      type="file"
      accept=".csv,.xlsx"
      aria-label="选择数据文件"
      @change="selectFile"
    />
    <label v-if="file?.name.toLowerCase().endsWith('.csv')"
      >CSV 分隔符
      <select v-model="delimiter">
        <option value="comma">逗号</option>
        <option value="semicolon">分号</option>
        <option value="tab">制表符</option>
      </select>
    </label>
    <label v-if="sheets.length > 1"
      >请选择工作表后点击导入<select v-model="sheet">
        <option v-for="(name, i) in sheets" :key="name" :value="i">
          {{ name }}
        </option>
      </select></label
    >
    <small
      >首行为列名，支持 UTF-8 CSV、XLSX。最多 2 MB、2,000 行、50 列。</small
    >
    <button class="ml-btn" :disabled="!file" @click="load">
      {{ pending ? "读取中…" : "导入数据" }}
    </button>
  </fieldset>
</template>
