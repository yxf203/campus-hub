<script setup lang="ts">
import { computed, onMounted, ref } from "vue";
import { errorMessage } from "../../../shared/api/client";
import { getM1Statistics } from "../api/admin";
import type { StatisticsRow } from "../types";

function shanghaiToday() {
  return new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).format(new Date());
}

function shiftDate(date: string, days: number) {
  const shifted = new Date(`${date}T00:00:00.000Z`);
  shifted.setUTCDate(shifted.getUTCDate() + days);
  return shifted.toISOString().slice(0, 10);
}

const today = shanghaiToday();
const from = ref(shiftDate(today, -6));
const to = ref(today);
const roomCode = ref("");
const rows = ref<StatisticsRow[]>([]);
const loading = ref(false);
const loaded = ref(false);
const error = ref("");

const rangeError = computed(() => {
  if (!from.value || !to.value) return "请选择开始日期和结束日期。";
  if (from.value > to.value) return "结束日期不能早于开始日期。";
  const dayCount =
    (Date.parse(`${to.value}T00:00:00Z`) -
      Date.parse(`${from.value}T00:00:00Z`)) /
      86_400_000 +
    1;
  if (dayCount > 366) return "一次最多查询 366 天。";
  return "";
});

function formatHours(value: number) {
  return value.toFixed(1);
}

function formatRate(value: number) {
  return `${(value * 100).toFixed(1)}%`;
}

async function loadStatistics() {
  error.value = "";
  if (rangeError.value) {
    error.value = rangeError.value;
    rows.value = [];
    loaded.value = true;
    return;
  }

  loading.value = true;
  rows.value = [];
  try {
    rows.value = await getM1Statistics({
      from: from.value,
      to: to.value,
      ...(roomCode.value.trim() ? { roomCode: roomCode.value.trim() } : {}),
    });
  } catch (cause) {
    error.value = errorMessage(cause, "统计数据暂时无法加载。");
  } finally {
    loading.value = false;
    loaded.value = true;
  }
}

onMounted(loadStatistics);
</script>

<template>
  <section class="m1-statistics-page">
    <div>
      <p class="eyebrow">M1 · ADMINISTRATION</p>
      <h1>预约统计</h1>
      <p class="muted">
        按上海日期查看授权房间的座位开放时长、预约使用、签到、取消与爽约情况。
      </p>
    </div>

    <form
      class="m1-card m1-form"
      :aria-busy="loading"
      @submit.prevent="loadStatistics"
    >
      <h2>查询条件</h2>
      <div class="m1-statistics-filters">
        <label class="m1-field">
          <span>开始日期</span>
          <input v-model="from" type="date" required :disabled="loading" />
        </label>
        <label class="m1-field">
          <span>结束日期</span>
          <input v-model="to" type="date" required :disabled="loading" />
        </label>
        <label class="m1-field">
          <span>房间编码（选填）</span>
          <input
            v-model="roomCode"
            type="text"
            maxlength="64"
            autocomplete="off"
            placeholder="例如 LIB-A"
            :disabled="loading"
          />
        </label>
      </div>
      <p class="muted">
        默认显示最近 7 天；留空房间编码可查看你有权限访问的全部房间。
      </p>
      <p v-if="rangeError" class="form-error" role="alert">
        {{ rangeError }}
      </p>
      <button
        type="submit"
        class="m1-primary-button"
        :disabled="loading || Boolean(rangeError)"
      >
        {{ loading ? "正在查询…" : "查询统计" }}
      </button>
    </form>

    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="loading" class="muted" role="status">正在加载统计数据…</p>
    <section v-else-if="loaded && !error && !rows.length" class="m1-card">
      <h2>暂无统计数据</h2>
      <p class="muted">所选日期和房间范围内没有可显示的记录。</p>
    </section>
    <section
      v-else-if="rows.length"
      class="m1-card"
      aria-labelledby="statistics-table-heading"
      :aria-busy="loading"
    >
      <h2 id="statistics-table-heading">每日房间统计</h2>
      <div
        class="m1-statistics-table-wrap"
        role="region"
        aria-label="统计表，可横向滚动"
        tabindex="0"
      >
        <table aria-label="M1 预约统计" class="m1-statistics-table">
          <thead>
            <tr>
              <th scope="col">日期</th>
              <th scope="col">房间</th>
              <th scope="col">开放座位小时</th>
              <th scope="col">预约座位小时</th>
              <th scope="col">利用率</th>
              <th scope="col">签到率</th>
              <th scope="col">取消数</th>
              <th scope="col">爽约数</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="row in rows" :key="`${row.date}-${row.roomCode}`">
              <td>{{ row.date }}</td>
              <td>{{ row.roomCode }}</td>
              <td>{{ formatHours(row.openSeatHours) }}</td>
              <td>{{ formatHours(row.reservedSeatHours) }}</td>
              <td>{{ formatRate(row.utilization) }}</td>
              <td>{{ formatRate(row.checkInRate) }}</td>
              <td>{{ row.cancellations }}</td>
              <td>{{ row.noShows }}</td>
            </tr>
          </tbody>
        </table>
      </div>
    </section>
  </section>
</template>

<style scoped>
.m1-statistics-page {
  display: grid;
  gap: 20px;
}

.m1-statistics-page h1 {
  margin-bottom: 8px;
}

.m1-statistics-filters {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 16px;
}

.m1-statistics-table-wrap {
  overflow-x: auto;
  border: 1px solid #e2e8f0;
  border-radius: 7px;
}

.m1-statistics-table-wrap:focus-visible {
  outline: 3px solid #93c5fd;
  outline-offset: 2px;
}

.m1-statistics-table {
  width: 100%;
  min-width: 780px;
  border-collapse: collapse;
  font-variant-numeric: tabular-nums;
  text-align: left;
}

.m1-statistics-table th,
.m1-statistics-table td {
  padding: 12px 14px;
  border-bottom: 1px solid #e2e8f0;
  white-space: nowrap;
}

.m1-statistics-table th {
  background: #f8fafc;
  font-size: 14px;
}

.m1-statistics-table tbody tr:last-child td {
  border-bottom: 0;
}

@media (max-width: 760px) {
  .m1-statistics-filters {
    grid-template-columns: 1fr;
  }
}
</style>
