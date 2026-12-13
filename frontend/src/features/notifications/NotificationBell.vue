<script setup lang="ts">
import { onMounted, onUnmounted, watch } from "vue";
import { useRoute } from "vue-router";
import { useIdentity } from "../identity/store";
import { useNotifications } from "./store";
const notices = useNotifications(),
  identity = useIdentity(),
  route = useRoute();
let timer: ReturnType<typeof setInterval> | undefined;
const refresh = () => {
  void notices.refresh();
};
watch(
  () => identity.user?.id,
  () => {
    notices.reset();
    refresh();
  },
  { immediate: true },
);
watch(() => route.fullPath, refresh);
onMounted(() => {
  timer = setInterval(refresh, 5000);
  window.addEventListener("notifications-changed", refresh);
  window.addEventListener("focus", refresh);
});
onUnmounted(() => {
  clearInterval(timer);
  notices.reset();
  window.removeEventListener("notifications-changed", refresh);
  window.removeEventListener("focus", refresh);
});
</script>
<template>
  <RouterLink
    to="/app/notifications"
    class="notification-bell"
    aria-label="通知"
    :title="
      notices.error ||
      `未读通知 ${notices.unreadCount} 条，待审批 ${notices.pendingCount} 项，报修待办 ${notices.m3TodoCount} 项`
    "
  >
    <svg
      aria-hidden="true"
      width="23"
      height="23"
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      stroke-width="1.8"
      stroke-linecap="round"
      stroke-linejoin="round"
    >
      <path d="M18 8a6 6 0 0 0-12 0c0 7-3 7-3 9h18c0-2-3-2-3-9M10 21h4" />
    </svg>
    <span
      v-if="notices.hasAttention"
      class="notification-dot"
      data-testid="notification-dot"
      aria-hidden="true"
    />
    <span class="sr-only">{{
      notices.error ||
      `未读通知 ${notices.unreadCount} 条，待审批 ${notices.pendingCount} 项，报修待办 ${notices.m3TodoCount} 项`
    }}</span>
  </RouterLink>
</template>
<style scoped>
.notification-bell {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  border-radius: 8px;
  color: inherit;
}
.notification-bell:hover {
  background: #eef2ff;
}
.notification-bell:focus-visible {
  outline: 2px solid #2563eb;
  outline-offset: 2px;
}
.notification-dot {
  position: absolute;
  top: 5px;
  right: 5px;
  width: 9px;
  height: 9px;
  border-radius: 50%;
  background: #dc2626;
  border: 2px solid white;
}
.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}
</style>
