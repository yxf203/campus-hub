<script setup lang="ts">
import { onBeforeUnmount, reactive, ref } from "vue";
import { useRouter } from "vue-router";
import axios from "axios";
import { findClassrooms } from "../api";
import { useM2Access } from "../store";
import {
  campusTime,
  defaultDate,
  displayTime,
  reasonLabels,
  windowError,
} from "../helpers";
import { errorMessage } from "../../../shared/api/client";
import type { Classroom, ClassroomPage, ClassroomQuery } from "../types";
import "../m2.css";
const router = useRouter();
const access = useM2Access();
const filters = reactive({
  date: defaultDate(),
  start: 9,
  end: 10,
  keyword: "",
  attendees: "",
  onlyAvailable: false,
});
const busy = ref(false);
const error = ref("");
const result = ref<ClassroomPage | null>(null);
let controller: AbortController | null = null;
let lastQuery: ClassroomQuery | null = null;
function changed() {
  controller?.abort();
  busy.value = false;
  result.value = null;
  lastQuery = null;
  error.value = "";
}
async function search(page = 1) {
  error.value = windowError(filters.date, filters.start, filters.end);
  const count =
    filters.attendees === "" ? undefined : Number(filters.attendees);
  if (
    count !== undefined &&
    (!Number.isSafeInteger(count) || count < 1 || count > 2147483647)
  )
    error.value = "预计人数必须是有效的正整数。";
  if (error.value) {
    result.value = null;
    return;
  }
  controller?.abort();
  const current = new AbortController();
  controller = current;
  const query: ClassroomQuery = {
    startsAt: campusTime(filters.date, filters.start),
    endsAt: campusTime(filters.date, filters.end),
    keyword: filters.keyword.trim(),
    expectedAttendees: count,
    onlyAvailable: filters.onlyAvailable,
    page,
    pageSize: 12,
  };
  busy.value = true;
  result.value = null;
  try {
    const data = await findClassrooms(query, current.signal);
    if (!current.signal.aborted) {
      result.value = data;
      lastQuery = query;
    }
  } catch (e) {
    if (!axios.isCancel(e)) error.value = errorMessage(e);
  } finally {
    if (controller === current) busy.value = false;
  }
}
async function apply(room: Classroom) {
  if (!lastQuery || room.availability !== "AVAILABLE") return;
  await router.push({
    path: "/app/m2/apply",
    query: {
      roomCode: room.roomCode,
      startsAt: lastQuery.startsAt,
      endsAt: lastQuery.endsAt,
      attendees: lastQuery.expectedAttendees?.toString(),
    },
  });
}
onBeforeUnmount(() => controller?.abort());
</script>
<template>
  <section class="m2-page">
    <RouterLink to="/app">返回工作区</RouterLink>
    <h1>教室查询</h1>
    <p class="m2-muted">
      查询可申请的整间教室，时间统一使用北京时间（Asia/Shanghai）。
    </p>
    <p class="m2-note">
      申请不占用教室；审批通过并完成资源确认后才可使用。已有个人预约或维修占用的时段不可申请，不会取消他人的预约。
    </p>
    <form class="m2-panel" @submit.prevent="search(1)">
      <div class="m2-grid">
        <label class="m2-field"
          >使用日期<input
            v-model="filters.date"
            type="date"
            required
            @input="changed"
        /></label>
        <label class="m2-field"
          >开始时间<select
            aria-label="开始时间"
            v-model.number="filters.start"
            @change="changed"
          >
            <option v-for="hour in 23" :key="hour" :value="hour - 1">
              {{ String(hour - 1).padStart(2, "0") }}:00
            </option>
          </select></label
        >
        <label class="m2-field"
          >结束时间<select
            aria-label="结束时间"
            v-model.number="filters.end"
            @change="changed"
          >
            <option v-for="hour in 23" :key="hour" :value="hour">
              {{ String(hour).padStart(2, "0") }}:00
            </option>
          </select></label
        >
        <label class="m2-field"
          >教室名称或编号<input
            v-model="filters.keyword"
            maxlength="120"
            placeholder="例如：教学楼、A101"
            @input="changed"
        /></label>
        <label class="m2-field"
          >预计人数（可选）<input
            v-model="filters.attendees"
            type="number"
            min="1"
            step="1"
            placeholder="输入正整数"
            @input="changed"
        /></label>
      </div>
      <div class="m2-actions">
        <label
          ><input
            v-model="filters.onlyAvailable"
            type="checkbox"
            @change="changed"
          />
          仅显示可申请教室</label
        ><el-button type="primary" native-type="submit" :loading="busy"
          >查询教室</el-button
        >
      </div>
    </form>
    <p v-if="error" role="alert" class="m2-error">{{ error }}</p>
    <p v-if="busy" role="status">正在查询教室与占用情况…</p>
    <template v-if="result">
      <p role="status">
        共 {{ result.total }} 间教室 · 状态更新于
        {{ displayTime(result.checkedAt) }}。提交时将再次校验。
      </p>
      <p v-if="!result.items.length" class="m2-panel">
        没有符合条件的教室。请调整日期、时段或筛选条件；若尚无资源，请由 M1
        负责人维护教室，由 M2 负责人配置申请规则。
      </p>
      <div class="m2-cards">
        <article
          v-for="room in result.items"
          :key="room.roomCode"
          class="m2-card"
        >
          <h2>{{ room.name }}</h2>
          <p class="m2-muted">{{ room.roomCode }}</p>
          <p>
            申请人数上限：{{ room.maxAttendees ?? "未配置"
            }}<span v-if="room.maxAttendees !== null"> 人</span>
          </p>
          <p class="m2-muted">这是经核实的申请上限，不代表剩余座位数。</p>
          <p v-if="room.availability === 'AVAILABLE'" class="m2-ok">
            当前可申请
          </p>
          <ul v-else class="m2-reasons">
            <li v-for="reason in room.reasons" :key="reason">
              {{ reasonLabels[reason] ?? reason }}
            </li>
          </ul>
          <el-button
            type="primary"
            :disabled="
              room.availability !== 'AVAILABLE' ||
              !access.permissions.includes('m2:application:create') ||
              !access.permissions.includes('m2:application:self:read')
            "
            @click="apply(room)"
            >申请整间教室</el-button
          >
        </article>
      </div>
      <div v-if="result.total > result.pageSize" class="m2-actions">
        <el-button :disabled="result.page <= 1" @click="search(result.page - 1)"
          >上一页</el-button
        ><span>第 {{ result.page }} 页</span
        ><el-button
          :disabled="result.page * result.pageSize >= result.total"
          @click="search(result.page + 1)"
          >下一页</el-button
        >
      </div>
    </template>
    <p v-else-if="!busy && !error" class="m2-muted">
      选择日期和时段后，点击“查询教室”。
    </p>
  </section>
</template>
