<script setup lang="ts">
import { ref } from "vue";
import { useRouter } from "vue-router";
import { useIdentity } from "../features/identity/store";
import { errorMessage } from "../shared/api/client";
const identity = useIdentity();
const router = useRouter();
const busy = ref(false);
const error = ref("");
async function logout() {
  busy.value = true;
  error.value = "";
  try {
    await identity.logout();
    await router.replace("/login");
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    busy.value = false;
  }
}
</script>
<template>
  <div class="workspace">
    <header class="app-header">
      <RouterLink to="/app" class="brand"
        ><span class="brand-mark" aria-hidden="true">C</span
        ><span>校园资源服务平台</span></RouterLink
      >
      <div class="account">
        <span>{{ identity.user?.displayName }}</span
        ><el-button :loading="busy" @click="logout">退出登录</el-button>
      </div>
    </header>
    <main class="workspace-content">
      <p class="eyebrow">WORKSPACE</p>
      <h1>工作区</h1>
      <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      <section class="empty-workspace">
        <div class="empty-symbol" aria-hidden="true">＋</div>
        <h2>欢迎，{{ identity.user?.displayName }}</h2>
        <p class="muted">你已进入工作区，更多功能将陆续开放。</p>
      </section>
    </main>
  </div>
</template>
