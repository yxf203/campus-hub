<script setup lang="ts">
import { ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import { useIdentity } from "./store";
import { safeDestination } from "../../app/redirect";
import { errorMessage } from "../../shared/api/client";
const identity = useIdentity();
const route = useRoute();
const router = useRouter();
const username = ref("");
const password = ref("");
const busy = ref(false);
const error = ref("");
async function submit() {
  if (busy.value) return;
  error.value = "";
  if (!username.value.trim() || !password.value) {
    error.value = "请输入账号和密码";
    return;
  }
  busy.value = true;
  try {
    await identity.login(username.value.trim(), password.value);
    password.value = "";
    await router.replace(safeDestination(route.query.redirect));
  } catch (e) {
    error.value = errorMessage(e);
    password.value = "";
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <main class="login-screen">
    <section class="welcome" aria-label="平台介绍">
      <a class="brand" href="/"
        ><span class="brand-mark" aria-hidden="true">C</span
        ><span>校园资源服务平台</span></a
      >
      <div class="welcome-copy">
        <p class="eyebrow">CAMPUS RESOURCE PLATFORM</p>
        <h1>校园资源，<br />从这里连接。</h1>
        <p class="welcome-note">让每一次使用，都井然有序。</p>
      </div>
      <div class="campus-art" aria-hidden="true">
        <div class="building b1"></div>
        <div class="building b2"></div>
        <div class="building b3"></div>
        <div class="ground"></div>
        <span class="orb"></span>
      </div>
      <p class="welcome-footer">统一入口 · 协作共建</p>
    </section>
    <section class="login-panel" aria-labelledby="login-title">
      <div class="login-card">
        <p class="eyebrow">欢迎回来</p>
        <h2 id="login-title">登录你的账号</h2>
        <p class="muted introduction">使用项目分配的账号进入工作区。</p>
        <form @submit.prevent="submit">
          <div class="field">
            <label for="username">账号</label
            ><el-input
              id="username"
              v-model="username"
              name="username"
              autocomplete="username"
              placeholder="请输入账号"
              maxlength="64"
              :disabled="busy"
              size="large"
            />
          </div>
          <div class="field">
            <label for="password">密码</label
            ><el-input
              id="password"
              v-model="password"
              name="password"
              type="password"
              autocomplete="current-password"
              placeholder="请输入密码"
              maxlength="128"
              show-password
              :disabled="busy"
              size="large"
            />
          </div>
          <p v-if="error" class="form-error" role="alert">{{ error }}</p>
          <el-button
            class="login-button"
            type="primary"
            native-type="submit"
            size="large"
            :loading="busy"
            >登录工作区
            <span v-if="!busy" aria-hidden="true">→</span></el-button
          >
        </form>
        <p class="login-help">账号由项目管理员分配。如需帮助，请联系管理员。</p>
      </div>
      <footer class="panel-footer">校园资源服务平台</footer>
    </section>
  </main>
</template>
