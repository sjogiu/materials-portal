import { createApp } from "vue";
import { createRouter, createWebHistory } from "vue-router";
import App from "./App.vue";
import Home from "./pages/Home.vue";
import ContentPage from "./pages/ContentPage.vue";
import Login from "./pages/Login.vue";
import Account from "./pages/Account.vue";
import Feedback from "./pages/Feedback.vue";
import {
  initialize,
  state,
  notify,
  recordVisit,
  mainPlatformLoginPath,
} from "./api";
import { recordCenterVisit } from "./center-visits";
import "./style.css";
import "./styles/portal.css";
import "./styles/feedback.css";
const router = createRouter({
  history: createWebHistory(),
  scrollBehavior: (to, from) => {
    const resourceSlug = state.categories.find(
      (category) => category.id === "resources",
    )?.slug;
    if (
      to.path === from.path &&
      to.params.slug === resourceSlug &&
      resourceSlug
    )
      return false;
    return { top: 0 };
  },
  routes: [
    { path: "/", component: Home },
    { path: "/columns/:slug", component: ContentPage },
    { path: "/content/:id", component: ContentPage },
    { path: "/search", component: ContentPage },
    {
      path: "/login",
      component: Login,
      meta: { authPage: true },
    },
    {
      path: "/register",
      component: Login,
      meta: { authPage: true, publicAuth: true },
    },
    {
      path: "/operator/login",
      component: Login,
      meta: { authPage: true, operatorLogin: true },
    },
    { path: "/account", component: Account, meta: { login: true } },
    {
      path: "/learning",
      component: () => import("./pages/Studio.vue"),
      meta: { login: true },
    },
    { path: "/feedback", component: Feedback },
    {
      path: "/operator",
      component: () => import("./pages/Admin.vue"),
      meta: { operator: true },
    },
    {
      path: "/operator/edit/:id",
      component: () => import("./pages/Editor.vue"),
      meta: { operator: true },
    },
    {
      path: "/operator/settings/:tab",
      component: () => import("./pages/Settings.vue"),
      meta: { operator: true },
    },
    { path: "/:pathMatch(.*)*", component: ContentPage },
  ],
});
const ready = initialize();
const biomedtechOrigin = "https://biomedtech.matbd.cn";
function fromBiomedtech() {
  try {
    return new URL(document.referrer).origin === biomedtechOrigin;
  } catch {
    return false;
  }
}
router.beforeEach(async (to, from) => {
  await ready;
  if (
    to.path === "/" &&
    !from.matched.length &&
    state.centerEnabled &&
    !state.user.authenticated &&
    (to.query.entry === "biomedtech" || fromBiomedtech())
  ) {
    window.location.replace("/auth/center/login?entry=biomedtech");
    return false;
  }
  if (to.meta.publicAuth && !state.localPublicAuthEnabled) {
    window.location.replace(mainPlatformLoginPath);
    return false;
  }
  if (to.meta.operator && !state.user.authenticated) return "/operator/login";
  if (to.path === "/learning" && !state.user.authenticated) {
    const id = String(to.query.dataset ?? "");
    if (/^[0-9]{1,24}$/.test(id))
      sessionStorage.setItem("learning.dataset", id);
    else sessionStorage.removeItem("learning.dataset");
    return { path: "/login", query: { entry: "learning" } };
  }
  if (to.meta.login && !state.user.authenticated) return "/login";
  if (to.meta.operator && state.user.role !== "OPERATOR") {
    notify("仅操作员可以访问内容管理", true);
    return "/";
  }
});
router.afterEach((to, from, failure) => {
  if (
    !failure &&
    !to.path.startsWith("/operator") &&
    (!from.matched.length ||
      to.fullPath.split("#")[0] !== from.fullPath.split("#")[0])
  ) {
    void recordVisit();
    recordCenterVisit(state.user.centerUserName);
  }
});
createApp(App).use(router).mount("#app");
