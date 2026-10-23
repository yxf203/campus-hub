<script setup lang="ts">
import { ref } from "vue";
import { useRouter } from "vue-router";
import { useIdentity } from "../features/identity/store";
import { useM1Access } from "../features/m1/store";
import { errorMessage } from "../shared/api/client";
const identity = useIdentity();
const m1 = useM1Access();
const router = useRouter();
const busy = ref(false);
const error = ref("");
async function logout() {
  busy.value = true;
  error.value = "";
  try {
    await identity.logout();
    m1.reset();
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
      <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      <RouterView />
    </main>
  </div>
</template>
