<script setup lang="ts">
import { computed, reactive, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import {
  send,
  state,
  refreshUser,
  notify,
  mainPlatformLoginPath,
} from "../api";
import materialsDataCenterLogo from "../assets/国家新材料大数据中心彩色.png";
const route = useRoute(),
  router = useRouter();
const isRegister = computed(() => route.path === "/register");
const isOperatorLogin = computed(() => route.meta.operatorLogin === true);
const forLearning = computed(
  () => route.path === "/login" && route.query.entry === "learning",
);
const centerLoginUrl = computed(() =>
  forLearning.value
    ? "/auth/center/login?entry=learning"
    : "/auth/center/login",
);
const isCenterLogin = computed(
  () => route.path === "/login" && !state.localPublicAuthEnabled,
);
const form = reactive({
  username: "",
  name: "",
  password: "",
  confirmation: "",
});
const busy = ref(false),
  error = ref("");
const handleSubmit = async () => {
  error.value = "";
  if (isRegister.value && form.password !== form.confirmation) {
    error.value = "两次输入的密码不一致";
    return;
  }
  busy.value = true;
  try {
    await send("/api/auth/" + (isRegister.value ? "register" : "login"), form);
    if (isRegister.value) {
      notify("注册成功，请使用新账号登录");
      form.password = "";
      form.confirmation = "";
      router.push("/login");
    } else {
      await refreshUser();
      router.push(
        isOperatorLogin.value
          ? "/operator"
          : forLearning.value
            ? "/learning"
            : "/",
      );
    }
  } catch (e) {
    error.value = (e as Error).message;
  } finally {
    busy.value = false;
  }
};
</script>
<template>
  <div class="auth-background">
    <header class="auth-topbar">
      <RouterLink to="/" class="auth-brand" aria-label="返回门户首页">
        <img
          :src="materialsDataCenterLogo"
          alt="新材料大数据中心 National Materials Big Data Center"
          width="300"
          height="60"
        />
        <span class="auth-brand-divider" aria-hidden="true"></span>
        <span class="auth-brand-copy">
          <strong>新一代生物医用材料科技数据资源节点</strong>
          <small>NEW GENERATION BIOMEDICAL MATERIALS DATA NODE</small>
        </span>
      </RouterLink>
      <RouterLink to="/" class="auth-home-link">
        <svg viewBox="0 0 24 24" aria-hidden="true">
          <path d="m14 6-6 6 6 6" />
          <path d="M8 12h11" />
        </svg>
        返回首页
      </RouterLink>
    </header>
    <div class="auth-stage">
      <div class="auth-shell">
        <div class="auth-story">
          <span class="eyebrow">MATERIALS CONNECT</span>
          <h1>连接数据<br />发现材料的<br /><em>更多可能</em></h1>
          <p>一个入口，汇聚材料资讯与创新资源。</p>
          <div class="auth-story-grid" aria-hidden="true"></div>
          <div class="auth-orb" aria-hidden="true">◈</div>
        </div>
        <section
          v-if="isCenterLogin"
          class="auth-form center-login"
          aria-labelledby="center-login-title"
        >
          <h2 id="center-login-title">账号登录</h2>
          <p class="center-login-description">
            使用中心账号认证，完成后返回本站。
          </p>
          <div v-if="route.query.error" class="inline-error" role="alert">
            {{ route.query.error }}
          </div>
          <a
            v-if="state.centerEnabled"
            class="center-login-button"
            :href="centerLoginUrl"
          >
            <span class="center-login-icon" aria-hidden="true">
              <svg
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                stroke-width="1.7"
                stroke-linecap="round"
                stroke-linejoin="round"
              >
                <path
                  d="M12 22c4-1.7 8-4.4 8-9.9V6l-8-3-8 3v6.1C4 17.6 8 20.3 12 22Z"
                />
                <path d="m8.8 12.3 2.1 2.1 4.4-4.4" />
              </svg>
            </span>
            <span>中心统一认证登录</span>
            <svg
              class="center-login-arrow"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path d="M4 12h15m-6-6 6 6-6 6" />
            </svg>
          </a>
          <p v-else class="inline-error" role="status">
            中心统一认证暂不可用，请稍后重试。
          </p>
          <p class="auth-switch center-login-register">
            还没有账号？ <a :href="mainPlatformLoginPath">注册账号</a>
          </p>
        </section>
        <form v-else class="auth-form" @submit.prevent="handleSubmit">
          <span class="mini-label">欢迎来到{{ state.site.name }}</span>
          <h2>
            {{
              isOperatorLogin
                ? "操作员登录"
                : isRegister
                  ? "创建账号"
                  : "账号登录"
            }}
          </h2>
          <p>
            {{
              isOperatorLogin
                ? "使用本站操作员账号进入内容管理后台"
                : isRegister
                  ? "注册后可使用本站个人中心"
                  : "使用本地账号，或通过中心统一认证进入"
            }}
          </p>
          <div
            v-if="error || route.query.error"
            class="inline-error"
            role="alert"
          >
            {{ error || route.query.error }}
          </div>
          <label
            >用户名<input
              v-model="form.username"
              required
              pattern="[A-Za-z0-9_]{3,32}"
              autocomplete="username"
              placeholder="3—32 位字母、数字或下划线" /></label
          ><label v-if="isRegister"
            >姓名 / 昵称<input
              v-model="form.name"
              required
              maxlength="60"
              autocomplete="nickname"
              placeholder="请输入姓名或昵称" /></label
          ><label
            >密码<input
              v-model="form.password"
              type="password"
              required
              :minlength="isRegister ? 10 : undefined"
              :autocomplete="isRegister ? 'new-password' : 'current-password'"
              placeholder="请输入密码" /></label
          ><label v-if="isRegister"
            >确认密码<input
              v-model="form.confirmation"
              type="password"
              required
              autocomplete="new-password"
              placeholder="再次输入密码" /></label
          ><button class="btn primary wide" :disabled="busy">
            {{
              busy ? "处理中…" : isRegister ? "注册普通人员账号" : "登录"
            }}</button
          ><template v-if="!isRegister && !isOperatorLogin"
            ><div class="divider">其他登录方式</div>
            <a
              v-if="state.centerEnabled"
              class="btn outline wide"
              :href="centerLoginUrl"
              >中心统一认证登录 →</a
            >
            <p v-else class="muted small">
              中心统一认证尚未配置，当前可使用本地账号。
            </p></template
          >
          <p v-if="!isOperatorLogin" class="auth-switch">
            {{ isRegister ? "已有账号？" : "还没有账号？" }}
            <RouterLink :to="isRegister ? '/login' : '/register'">{{
              isRegister ? "立即登录" : "注册账号"
            }}</RouterLink>
          </p>
        </form>
      </div>
    </div>
    <footer class="auth-footer">
      <span>版权所有：{{ state.site.name }}</span>
      <span>新一代生物医用材料科技数据资源节点</span>
    </footer>
  </div>
</template>

<style scoped>
.center-login h2 {
  margin: 0 0 12px;
  color: #173552;
  font-size: 34px;
}
.center-login > .center-login-description {
  margin: 0 0 32px;
  color: #516a80;
  font-size: 15px;
}
.center-login-button {
  display: grid;
  grid-template-columns: 40px minmax(0, 1fr) 20px;
  align-items: center;
  gap: 14px;
  min-height: 66px;
  padding: 12px 16px;
  border: 1px solid #185789;
  border-radius: 10px;
  background: #185789;
  color: #fff;
  font-size: 17px;
  font-weight: 650;
  line-height: 1.4;
  text-decoration: none;
  transition: background-color 160ms ease;
}
.center-login-button:hover {
  background: #104572;
}
.center-login-button:focus-visible {
  outline: 3px solid #488cb8;
  outline-offset: 4px;
}
.center-login-icon {
  display: grid;
  place-items: center;
  width: 40px;
  height: 40px;
  border-radius: 8px;
  background: rgb(255 255 255 / 15%);
}
.center-login-icon svg {
  width: 24px;
  height: 24px;
}
.center-login-arrow {
  width: 20px;
  height: 20px;
}
.center-login > .center-login-register {
  margin: 22px 0 0;
  color: #516a80;
  font-size: 14px;
}
.center-login-register a:hover {
  text-decoration: underline;
}
@media (max-width: 700px) {
  .center-login h2 {
    font-size: 28px;
  }
  .center-login-button {
    gap: 10px;
    font-size: 16px;
  }
}
</style>
