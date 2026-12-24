<script setup lang="ts">
import { ref, onMounted, onBeforeUnmount } from "vue";
import { api, send } from "../api";
import { endpoint, type Table, type Config } from "./workflow";
import Datasets from "./Datasets.vue";
const props = defineProps<{ initial?: string }>();
const emit = defineEmits<{
  loaded: [data: Table, name: string, kind: "file", origin: Config["source"]];
}>();
const localTest = ["localhost", "127.0.0.1"].includes(location.hostname);
const base = endpoint + "/platform";
type Status = { connected: boolean; available: boolean; insecure: boolean };
const status = ref<Status>(),
  busy = ref(""),
  problem = ref(""),
  img = ref(""),
  code = ref(""),
  username = ref(""),
  password = ref(""),
  pending = ref(props.initial || ""),
  form = ref(false);
let active = true;
onBeforeUnmount(() => {
  active = false;
  password.value = "";
});
async function run(label: string, work: () => Promise<void>) {
  if (busy.value) return;
  busy.value = label;
  problem.value = "";
  try {
    await work();
  } catch (e) {
    problem.value = (e as Error).message;
  } finally {
    busy.value = "";
  }
}
async function refresh() {
  status.value = await api<Status>(base, { cache: "no-store" });
}
async function captcha() {
  code.value = "";
  img.value = "";
  const data = await send(base + "/captcha");
  img.value = "data:image/gif;base64," + data.image;
}
async function choose(id: string) {
  pending.value = id;
  if (!status.value) await refresh();
  if (!status.value?.connected && status.value?.available) {
    form.value = true;
    await captcha();
    return;
  }
  await load();
}
async function load() {
  busy.value = "正在逐页读取并校验全部记录，请稍候…";
  try {
    const path = status.value?.connected ? base : endpoint;
    const { table, source } = await send(path + "/datasets/" + pending.value);
    if (active)
      emit("loaded", table, source.title, "file", {
        id: source.id,
        title: source.title,
        templateId: source.templateId,
        version: source.version,
        importedAt: Date.now(),
      });
  } catch (e) {
    await refresh();
    throw e;
  }
}
async function connect() {
  if (!crypto.subtle) throw new Error("请在 HTTPS 或本机 localhost 环境登录");
  const bytes = new TextEncoder().encode(password.value);
  password.value = "";
  const hash = await crypto.subtle.digest("SHA-256", bytes);
  bytes.fill(0);
  const digest = Array.from(new Uint8Array(hash), (v) =>
    v.toString(16).padStart(2, "0"),
  ).join("");
  try {
    status.value = await send(base + "/connect", {
      username: username.value.trim(),
      digest,
      code: code.value.trim(),
    });
  } catch (e) {
    await captcha();
    throw e;
  }
  form.value = false;
  img.value = "";
  code.value = "";
  username.value = "";
  if (pending.value && active) await load();
}
async function disconnect() {
  status.value = await send(base + "/disconnect");
  pending.value = "";
}
onMounted(() =>
  run("正在检查连接…", async () => {
    await refresh();
    if (pending.value) await choose(pending.value);
  }),
);
</script>
<template>
  <div class="platform-import">
    <div class="connection">
      <div>
        <strong>{{
          status?.connected ? "已连接数据平台" : "数据平台个人账号"
        }}</strong>
        <p v-if="status?.connected">
          本次连接最多保留 30 分钟，仅当前门户会话可用。
        </p>
        <p v-else-if="status && !status.available">
          个人登录需要安全的平台地址。可浏览目录或使用管理员已配置的只读授权。
        </p>
        <p v-else>使用独立的数据平台账号读取公开公益数据集。密码不保存。</p>
      </div>
      <button
        type="button"
        class="ml-btn"
        :disabled="!!busy"
        v-if="status?.connected"
        @click="run('正在断开…', disconnect)"
      >
        断开连接
      </button>
      <button
        type="button"
        class="ml-btn primary"
        :disabled="!!busy"
        v-else-if="status?.available && !form"
        @click="
          run('获取验证码…', async () => {
            form = true;
            await captcha();
          })
        "
      >
        连接数据平台
      </button>
      <button
        v-else-if="!status && !busy"
        class="ml-btn"
        @click="run('检查连接…', refresh)"
      >
        重试
      </button>
    </div>
    <form
      v-if="form"
      @submit.prevent="run('正在验证账号…', connect)"
      autocomplete="off"
    >
      <p v-if="pending">连接后将自动导入选中的数据集。</p>
      <p class="warning" v-if="status?.insecure && localTest">
        本机测试 · 平台使用 HTTP，密码摘要和令牌可能被截获，请使用测试账号。
      </p>
      <div class="credentials">
        <label
          >数据平台账号<input
            required
            maxlength="128"
            v-model="username"
            autocomplete="off"
        /></label>
        <label
          >密码<input
            required
            type="password"
            v-model="password"
            autocomplete="new-password"
        /></label>
        <label
          >图片验证码<input
            required
            maxlength="16"
            v-model="code"
            autocomplete="off"
        /></label>
        <button
          type="button"
          :disabled="!!busy"
          @click="run('获取验证码…', captcha)"
          title="点击刷新验证码"
        >
          <img v-if="img" :src="img" alt="验证码" />换一张
        </button>
      </div>
      <button type="submit" class="ml-btn primary" :disabled="!!busy || !img">
        {{ pending ? "登录并导入" : "登录并连接" }}
      </button>
      <button
        type="button"
        class="ml-btn"
        :disabled="!!busy"
        @click="
          form = false;
          pending = '';
          password = '';
          code = '';
          img = '';
        "
      >
        取消
      </button>
    </form>
    <p v-if="busy" role="status">{{ busy }}</p>
    <p v-if="problem" class="ml-error" role="alert">{{ problem }}</p>
    <Datasets
      v-if="!form"
      :inert="!!busy"
      choose
      @pick="(id) => run('正在准备导入…', () => choose(id))"
    />
  </div>
</template>
<style scoped>
.connection,
.credentials {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 14px;
  justify-content: space-between;
}
.connection,
form {
  padding: 18px;
  background: #f2f8ff;
  border-radius: 10px;
  margin: 12px 0 18px;
}
.connection p,
form p {
  margin: 5px 0;
  color: #486581;
  font-size: 14px;
}
.credentials {
  align-items: end;
  justify-content: start;
  margin: 12px 0 18px;
}
.credentials label {
  display: grid;
  gap: 7px;
  flex: 1 1 140px;
  min-width: 0;
  font-size: 14px;
}
.credentials input {
  width: 100%;
  min-width: 0;
  background: white;
}
.credentials button {
  display: flex;
  align-items: center;
  gap: 8px;
  color: #1266a7;
}
.credentials img {
  max-width: 130px;
  height: 40px;
}
form .warning {
  color: #9d4500;
}
form .ml-btn {
  margin-right: 10px;
}
</style>
