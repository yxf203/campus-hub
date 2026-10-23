<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useIdentity } from "../../identity/store";
import { errorMessage } from "../../../shared/api/client";
import { useM1Access } from "../store";

const identity = useIdentity();
const m1 = useM1Access();
const error = ref("");

onMounted(async () => {
  try {
    await m1.restore();
  } catch (cause) {
    error.value = errorMessage(cause, "M1 管理功能暂时无法连接。");
  }
});
</script>

<template>
  <section>
    <p class="eyebrow">WORKSPACE</p>
    <h1>工作区</h1>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <section class="empty-workspace">
      <div class="empty-symbol" aria-hidden="true">＋</div>
      <h2>欢迎，{{ identity.user?.displayName }}</h2>
      <p class="muted">从这里进入你有权限使用的校园资源功能。</p>
      <nav class="workspace-links" aria-label="M1 管理功能">
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:availability:read')"
          to="/app/m1/search"
          class="workspace-link"
        >
          <span>自习座位预约</span>
          <span class="muted">查看可用房间和座位并提交预约 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:booking:self:read')"
          to="/app/m1/bookings"
          class="workspace-link"
        >
          <span>我的预约</span>
          <span class="muted">查看当前预约、签到或提前取消 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:rooms:manage')"
          to="/app/m1/admin/rooms"
          class="workspace-link"
        >
          <span>房间与座位</span>
          <span class="muted">维护房间开放时段和座位信息 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:roles:manage')"
          to="/app/m1/admin/roles"
          class="workspace-link"
        >
          <span>M1 角色与范围</span>
          <span class="muted">组合固定权限并分配管理范围 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:statistics:read')"
          to="/app/m1/admin/statistics"
          class="workspace-link"
        >
          <span>预约统计</span>
          <span class="muted">按日期和房间查看座位使用情况 →</span>
        </RouterLink>
        <p v-if="m1.ready && !m1.user?.permissions.length" class="muted">
          目前没有已分配的 M1 功能权限，请联系管理员。
        </p>
      </nav>
    </section>
  </section>
</template>
