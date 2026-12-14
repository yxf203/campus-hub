<script setup lang="ts">
import { ref, watch } from "vue";
import { api } from "../../shared/api/client";
import { time } from "./api";

type Fault = { roomCode: string; faultSummary: string; reportedAt: string };
const props = defineProps<{ roomCode: string }>();
const faults = ref<Fault[]>([]);
const state = ref<"loading" | "ready" | "failed">("loading");
const attempt = ref(0);
watch(
  [() => props.roomCode, attempt],
  async ([roomCode], _, onCleanup) => {
    const controller = new AbortController();
    onCleanup(() => controller.abort());
    state.value = "loading";
    faults.value = [];
    try {
      const { data } = await api.get<Fault[]>("/m3/fault-advisories", {
        params: { roomCode },
        signal: controller.signal,
        timeout: 5000,
      });
      if (controller.signal.aborted) return;
      if (
        !Array.isArray(data) ||
        data.some((f) => f.roomCode !== roomCode || !f.faultSummary)
      ) {
        state.value = "failed";
        return;
      }
      faults.value = data;
      state.value = "ready";
    } catch {
      if (!controller.signal.aborted) state.value = "failed";
    }
  },
  { immediate: true },
);
</script>
<template>
  <aside
    v-if="state !== 'ready' || faults.length"
    aria-label="教室报修"
    aria-live="polite"
  >
    <p v-if="state === 'loading'">正在查询当前报修…</p>
    <template v-else-if="state === 'failed'">
      暂时无法查询教室报修，可继续查看和处理申请。
      <el-button link type="primary" @click="attempt++">重试查询报修</el-button>
    </template>
    <template v-else>
      <strong><span aria-hidden="true">🔧</span> 有报修</strong>
      <ul>
        <li v-for="(fault, index) in faults" :key="index">
          {{ fault.faultSummary }} · {{ time(fault.reportedAt) }} 登记
        </li>
      </ul>
      报修不改变申请和预约状态，使用前请留意以上问题。
    </template>
  </aside>
</template>
<style scoped>
aside {
  background: #fff7e6;
  color: #704715;
  border-left: 3px solid #db9222;
  padding: 12px 16px;
  border-radius: 6px;
  margin: 16px 0;
  line-height: 1.6;
}
p,
ul {
  margin: 4px 0;
}
</style>
