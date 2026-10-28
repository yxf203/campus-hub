<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { useIdentity } from "../features/identity/store";
import { useM1Access } from "../features/m1/store";
import { useM2Access } from "../features/m2/store";
import { errorMessage } from "../shared/api/client";
import NotificationBell from "../features/notifications/NotificationBell.vue";
const identity = useIdentity();
const m1 = useM1Access();
const m2 = useM2Access();
const m2AccessError = ref(false);
async function refreshM2Access() {
  m2AccessError.value = false;
  try {
    await m2.restore();
  } catch {
    m2AccessError.value = true;
  }
}
onMounted(refreshM2Access);
const router = useRouter();
const busy = ref(false);
const error = ref("");
async function logout() {
  busy.value = true;
  error.value = "";
  try {
    await identity.logout();
    m1.reset();
    m2.reset();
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
        <span
          v-if="identity.user"
          class="account-username"
          aria-label="当前登录账号"
          :title="identity.user.username"
          >{{ identity.user.username }}</span
        >
        <NotificationBell />
        <el-button :loading="busy" @click="logout">退出登录</el-button>
      </div>
    </header>
    <main class="workspace-content">
      <p v-if="error" role="alert" class="form-error">{{ error }}</p>
      <p v-if="m2AccessError" role="status">
        M2 权限暂时无法读取。<el-button link @click="refreshM2Access"
          >重试</el-button
        >
      </p>
      <RouterView />
    </main>
  </div>
</template>
<style scoped>
.account-username {
  max-width: min(12rem, 35vw);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
</style>
