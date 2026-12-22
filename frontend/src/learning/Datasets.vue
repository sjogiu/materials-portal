<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { api } from "../api";
type Item = {
  id: string;
  title: string;
  category: string;
  access: string;
  template: string;
  author: string;
  count: number;
  industry: string;
  product: string;
};
type Detail = {
  id: string;
  title: string;
  summary: string;
  readable: boolean;
  template: string;
  version: string;
};
const props = defineProps<{
  directory?: string;
  name?: string;
  templateName?: string;
  creator?: string;
  choose?: boolean;
}>();
const emit = defineEmits<{ pick: [id: string] }>();
const list = ref<Item[]>([]),
  error = ref(""),
  loading = ref(false),
  page = ref(1),
  keyword = ref(""),
  detail = ref<Detail>(),
  dialog = ref<HTMLDialogElement>();
const contains = (text: string, filter = "") =>
  text.toLowerCase().includes(filter.trim().toLowerCase());
const matches = computed(() =>
  list.value.filter(
    (x) =>
      contains(x.title, props.name || keyword.value) &&
      contains(x.template, props.templateName) &&
      contains(x.author, props.creator),
  ),
);
const pages = computed(() => Math.max(1, Math.ceil(matches.value.length / 8)));
const path = "/api/public/resources/datasets";
let generation = 0;
async function load() {
  const n = ++generation;
  error.value = "";
  loading.value = true;
  list.value = [];
  try {
    const data = await api<{ items: Item[] }>(
      path + "?directory=" + encodeURIComponent(props.directory || ""),
    );
    if (n === generation) list.value = data.items;
  } catch (e) {
    if (n === generation) error.value = (e as Error).message;
  } finally {
    if (n === generation) loading.value = false;
  }
}
watch(() => props.directory, load, { immediate: true });
watch(matches, () => (page.value = 1));
async function show(id: string) {
  error.value = "";
  try {
    const data = await api<Detail>(path + "/" + id);
    detail.value = {
      ...data,
      readable:
        data.readable &&
        list.value.some((x) => x.id === id && x.access === "公益"),
    };
    dialog.value?.showModal();
  } catch (e) {
    error.value = (e as Error).message;
  }
}
</script>
<template>
  <div class="datasets">
    <input
      v-if="choose"
      type="search"
      v-model="keyword"
      placeholder="搜索数据集名称"
      aria-label="搜索数据集名称"
    />
    <p v-if="loading" role="status">正在读取平台数据集…</p>
    <p v-else-if="error" role="alert">
      {{ error }} <button @click="load">重试</button>
    </p>
    <template v-else>
      <div class="grid-scroll">
        <table>
          <thead>
            <tr>
              <th>数据集名称</th>
              <th>模板 / 科学分类</th>
              <th>级别</th>
              <th>数据量</th>
              <th>操作</th>
            </tr>
          </thead>
          <tbody>
            <tr
              v-for="item in matches.slice((page - 1) * 8, page * 8)"
              :key="item.id"
            >
              <td>
                <button @click="show(item.id)">{{ item.title }}</button>
              </td>
              <td>
                {{ item.template }}<small>{{ item.category }}</small>
              </td>
              <td>{{ item.access }}</td>
              <td>{{ item.count.toLocaleString() }}</td>
              <td>
                <button @click="show(item.id)">详情</button>
                <button
                  class="import-link"
                  v-if="choose && item.access === '公益'"
                  @click="emit('pick', item.id)"
                >
                  导入分析
                </button>
              </td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="!matches.length">当前筛选条件下暂无数据集</p>
      <footer>
        共 {{ matches.length }} 项
        <button :disabled="page <= 1" @click="page--">上一页</button
        >{{ page }} / {{ pages
        }}<button :disabled="page >= pages" @click="page++">下一页</button>
      </footer>
    </template>
    <dialog ref="dialog">
      <template v-if="detail">
        <h2>{{ detail.title }}</h2>
        <p>{{ detail.template }} · 版本 {{ detail.version || "未标注" }}</p>
        <p>{{ detail.summary || "暂无摘要" }}</p>
        <p>
          {{
            detail.readable
              ? "原始行读取需要数据平台授权。"
              : "此处仅开放公开公益数据集的导入。"
          }}
        </p>
        <footer>
          <button @click="dialog?.close()">关闭</button>
          <template v-if="detail.readable"
            ><button
              class="btn primary"
              v-if="choose"
              @click="
                dialog?.close();
                emit('pick', detail.id);
              "
            >
              导入并分析
            </button>
            <RouterLink
              v-else
              class="btn primary"
              :to="{ path: '/learning', query: { dataset: detail.id } }"
              >智能分析 →</RouterLink
            ></template
          >
        </footer>
      </template>
    </dialog>
  </div>
</template>
<style scoped>
.datasets {
  min-width: 0;
  font-size: 14px;
}
.grid-scroll {
  overflow: auto;
}
table {
  width: 100%;
  min-width: 630px;
  border-collapse: collapse;
  text-align: left;
}
th,
td {
  padding: 13px 10px;
  border-bottom: 1px solid #dfebf5;
}
th {
  white-space: nowrap;
  background: #f1f6fc;
}
td:first-child {
  width: 39%;
}
td:last-child {
  white-space: nowrap;
}
small {
  display: block;
  color: #62778e;
  margin-top: 5px;
}
button:not(.primary) {
  color: #145fa6;
  text-align: left;
}
.import-link {
  margin-left: 12px;
  font-weight: 600;
}
button:hover {
  text-decoration: underline;
}
button:disabled {
  opacity: 0.4;
}
footer {
  display: flex;
  justify-content: flex-end;
  align-items: center;
  gap: 16px;
  padding: 16px 0;
}
input {
  max-width: 420px;
  margin-bottom: 15px;
}
dialog {
  width: min(620px, 94%);
  padding: 26px;
  border: none;
  border-radius: 12px;
  color: #183858;
  max-height: 82vh;
  overflow: auto;
}
dialog::backdrop {
  background: #142c4e77;
}
p {
  margin: 16px 0;
  line-height: 1.8;
  overflow-wrap: anywhere;
}
</style>
