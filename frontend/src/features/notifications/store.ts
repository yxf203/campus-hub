import { computed, ref } from "vue";
import { defineStore } from "pinia";
import { api } from "../../shared/api/client";
import { useIdentity } from "../identity/store";
export const useNotifications = defineStore("notifications", () => {
  const unreadCount = ref(0),
    pendingCount = ref(0),
    error = ref("");
  const hasAttention = computed(
    () => unreadCount.value > 0 || pendingCount.value > 0,
  );
  let generation = 0;
  function reset() {
    generation++;
    unreadCount.value = 0;
    pendingCount.value = 0;
    error.value = "";
  }
  async function refresh() {
    const identity = useIdentity();
    if (!identity.user) {
      reset();
      return;
    }
    const request = ++generation;
    const reviewer = identity.user.permissions.includes("m2:approval:read");
    const results = await Promise.allSettled([
      api.get<{ unreadCount: number }>("/notifications/summary"),
      reviewer
        ? api.get<{ pendingCount: number }>("/m2/approval/tasks", {
            params: { page: 1, pageSize: 1, status: "PENDING" },
          })
        : Promise.resolve(null),
    ]);
    if (request !== generation) return;
    const [notices, tasks] = results;
    if (notices.status === "fulfilled")
      unreadCount.value = notices.value.data.unreadCount;
    if (tasks.status === "fulfilled")
      pendingCount.value = tasks.value?.data.pendingCount ?? 0;
    error.value = results.some((r) => r.status === "rejected")
      ? "通知或待办状态暂不可用，请稍后重试。"
      : "";
  }
  return { unreadCount, pendingCount, hasAttention, error, refresh, reset };
});
