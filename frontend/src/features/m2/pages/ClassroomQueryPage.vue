<script setup lang="ts">
import { computed, onBeforeUnmount, reactive, ref } from "vue";
import { useRouter } from "vue-router";
import axios from "axios";
import { findClassroomsHourly, getFaultAdvisories } from "../api";
import { useM2Access } from "../store";
import { defaultDate, displayTime, reasonLabels } from "../helpers";
import { errorMessage } from "../../../shared/api/client";
import type {
  FaultAdvisory,
  HourlyAvailabilitySlot,
  HourlyClassroom,
  HourlyClassroomPage,
  HourlyClassroomQuery,
  PendingApplicationWindow,
} from "../types";
import "../m2.css";

const router = useRouter();
const access = useM2Access();
const filters = reactive({
  date: defaultDate(),
  buildingCode: "JA" as "JA" | "JB",
  keyword: "",
  attendees: "",
  onlyAvailable: false,
});
const busy = ref(false);
const error = ref("");
const repairUnavailable = ref(false);
const result = ref<HourlyClassroomPage | null>(null);
const advisories = ref<FaultAdvisory[]>([]);
const selection = ref<{
  roomCode: string;
  startHour: number;
  endHour: number;
} | null>(null);
let controller: AbortController | null = null;
let lastQuery: HourlyClassroomQuery | null = null;

const selectedRoom = computed(
  () =>
    result.value?.items.find(
      (item) => item.roomCode === selection.value?.roomCode,
    ) ?? null,
);
const selectedWindow = computed(() => {
  if (!selection.value) return null;
  return {
    startsAt: `${filters.date}T${String(selection.value.startHour).padStart(2, "0")}:00:00+08:00`,
    endsAt: `${filters.date}T${String(selection.value.endHour).padStart(2, "0")}:00:00+08:00`,
  };
});
const selectedPending = computed(() => {
  if (!selectedRoom.value || !selection.value || !selectedWindow.value)
    return [] as PendingApplicationWindow[];
  const all = selectedRoom.value.slots
    .filter((slot) => slot.status === "PENDING_APPLICATION")
    .flatMap((slot) => slot.pendingApplications);
  const unique = all.filter(
    (item, index) =>
      all.findIndex(
        (other) =>
          other.startsAt === item.startsAt && other.endsAt === item.endsAt,
      ) === index,
  );
  const selectedStart = Date.parse(selectedWindow.value.startsAt);
  const selectedEnd = Date.parse(selectedWindow.value.endsAt);
  return unique
    .filter(
      (item) =>
        Date.parse(item.startsAt) < selectedEnd &&
        Date.parse(item.endsAt) > selectedStart,
    )
    .map((item) => ({
      startsAt: new Date(
        Math.max(Date.parse(item.startsAt), selectedStart),
      ).toISOString(),
      endsAt: new Date(
        Math.min(Date.parse(item.endsAt), selectedEnd),
      ).toISOString(),
    }));
});
const selectedFaults = computed(() =>
  advisories.value.filter(
    (item) => item.roomCode === selectedRoom.value?.roomCode,
  ),
);

function changed(clearSelection = true) {
  controller?.abort();
  busy.value = false;
  result.value = null;
  advisories.value = [];
  repairUnavailable.value = false;
  lastQuery = null;
  error.value = "";
  if (clearSelection) selection.value = null;
}

function selectable(slot: HourlyAvailabilitySlot) {
  return slot.status === "AVAILABLE" || slot.status === "PENDING_APPLICATION";
}

function selectSlot(room: HourlyClassroom, hour: number) {
  const slot = room.slots[hour];
  if (!slot || !selectable(slot) || hour === 23) return;
  const current = selection.value;
  if (
    !current ||
    current.roomCode !== room.roomCode ||
    (hour >= current.startHour && hour < current.endHour)
  ) {
    selection.value = {
      roomCode: room.roomCode,
      startHour: hour,
      endHour: hour + 1,
    };
    return;
  }
  const startHour = Math.min(current.startHour, hour);
  const endHour = Math.max(current.endHour, hour + 1);
  if (endHour - startHour > 4) {
    error.value = "一次只能选择连续 1–4 小时，请缩短所选时段。";
    return;
  }
  const range = room.slots.slice(startHour, endHour);
  if (range.some((item) => !selectable(item))) {
    error.value = "选择的连续时段中有不可申请小时，请调整选择。";
    return;
  }
  error.value = "";
  selection.value = { roomCode: room.roomCode, startHour, endHour };
}

function slotText(slot: HourlyAvailabilitySlot) {
  if (slot.status === "AVAILABLE") return "可申请";
  if (slot.status === "PENDING_APPLICATION") return "待审 · 仍可申请";
  if (slot.status === "BOOKED") return "已有预约/占用";
  return (
    slot.reasonCodes.map((code) => reasonLabels[code] ?? code).join("、") ||
    "不可申请"
  );
}

function isSelected(room: HourlyClassroom, hour: number) {
  return (
    selection.value?.roomCode === room.roomCode &&
    hour >= selection.value.startHour &&
    hour < selection.value.endHour
  );
}

async function search(page = 1) {
  changed(page === 1);
  const count =
    filters.attendees === "" ? undefined : Number(filters.attendees);
  if (
    count !== undefined &&
    (!Number.isSafeInteger(count) || count < 1 || count > 2147483647)
  ) {
    error.value = "预计人数必须是有效的正整数。";
    return;
  }
  if (!/^\d{4}-\d{2}-\d{2}$/.test(filters.date)) {
    error.value = "请选择有效的使用日期。";
    return;
  }
  const current = new AbortController();
  controller = current;
  const query: HourlyClassroomQuery = {
    date: filters.date,
    buildingCode: filters.buildingCode,
    keyword: filters.keyword.trim(),
    expectedAttendees: count,
    onlyAvailable: filters.onlyAvailable,
    page,
    pageSize: 12,
  };
  busy.value = true;
  try {
    const data = await findClassroomsHourly(query, current.signal);
    if (current.signal.aborted) return;
    result.value = data;
    lastQuery = query;
    if (
      selection.value &&
      !data.items.some((room) => room.roomCode === selection.value?.roomCode)
    )
      selection.value = null;
    try {
      advisories.value = await getFaultAdvisories(
        data.items.map((room) => room.roomCode),
        current.signal,
      );
      repairUnavailable.value = false;
    } catch (e) {
      if (!axios.isCancel(e) && !current.signal.aborted) {
        advisories.value = [];
        repairUnavailable.value = true;
      }
    }
  } catch (e) {
    if (!axios.isCancel(e) && !current.signal.aborted)
      error.value = errorMessage(e);
  } finally {
    if (controller === current) busy.value = false;
  }
}

async function apply(room: HourlyClassroom) {
  if (
    !lastQuery ||
    !selection.value ||
    selection.value.roomCode !== room.roomCode
  )
    return;
  await router.push({
    path: "/app/m2/apply",
    query: {
      roomCode: room.roomCode,
      buildingCode: room.buildingCode,
      buildingName: room.buildingName,
      date: lastQuery.date,
      startsAt: selectedWindow.value?.startsAt,
      endsAt: selectedWindow.value?.endsAt,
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
      先选日期和教学楼，再按小时选择连续时段。时间统一使用北京时间。
    </p>
    <p class="m2-note">
      待审批申请以黄色提示但不占用教室；个人预约或已生效的整教室占用会阻止申请。
    </p>
    <form class="m2-panel" @submit.prevent="search(1)">
      <div class="m2-grid">
        <label class="m2-field"
          >使用日期<input
            v-model="filters.date"
            type="date"
            required
            @change="changed()"
        /></label>
        <label class="m2-field"
          >教学楼
          <select
            v-model="filters.buildingCode"
            aria-label="教学楼"
            @change="changed()"
          >
            <option value="JA">A教学楼（JA）</option>
            <option value="JB">智华楼（JB）</option>
          </select>
        </label>
        <label class="m2-field"
          >教室名称或编号<input
            v-model="filters.keyword"
            maxlength="120"
            placeholder="例如：JA101"
            @input="changed()"
        /></label>
        <label class="m2-field"
          >预计人数（可选）<input
            v-model="filters.attendees"
            type="number"
            min="1"
            step="1"
            placeholder="输入正整数"
            @input="changed()"
        /></label>
      </div>
      <div class="m2-actions">
        <label
          ><input
            v-model="filters.onlyAvailable"
            type="checkbox"
            @change="changed()"
          />
          仅显示可申请时段</label
        >
        <el-button type="primary" native-type="submit" :loading="busy"
          >查询教室</el-button
        >
      </div>
    </form>

    <p v-if="error" role="alert" class="m2-error">
      暂时无法查询，时段状态未知，当前不能提交教室申请。{{ error
      }}<el-button link @click="search(result?.page ?? 1)">重试查询</el-button>
    </p>
    <p v-if="repairUnavailable && result" role="status" class="m2-warning">
      报修信息暂时无法查询；当前只显示预约状态，不能据此判断房间没有报修。<el-button
        link
        @click="search(result?.page ?? 1)"
        >重试</el-button
      >
    </p>
    <p v-if="busy" role="status">正在查询教室与逐小时状态…</p>
    <template v-if="result">
      <p role="status">
        共 {{ result.total }} 间教室 · 状态更新于
        {{ displayTime(result.checkedAt) }}。提交时将再次校验。
      </p>
      <div class="m2-hourly-legend" aria-label="时段状态图例">
        <span><i class="available" />可申请</span
        ><span><i class="pending" />有待审申请，仍可申请</span>
        <span><i class="booked" />已有预约或占用</span
        ><span><i class="unavailable" />不可申请</span
        ><span>查询失败时状态未知且不可选</span>
      </div>
      <p v-if="!result.items.length" class="m2-panel">
        没有符合筛选条件的教室。
      </p>
      <div class="m2-hourly-rooms">
        <article
          v-for="room in result.items"
          :key="room.roomCode"
          class="m2-panel m2-hourly-room"
        >
          <div class="m2-hourly-room-heading">
            <div>
              <h2>
                {{ room.buildingName }}（{{ room.buildingCode }}）·
                {{ room.roomCode }}
              </h2>
              <p>
                {{ room.roomName }} · 整室申请人数上限：{{
                  room.maxAttendees ?? "未配置"
                }}<span v-if="room.maxAttendees !== null"> 人</span>
              </p>
            </div>
            <span
              v-if="advisories.some((item) => item.roomCode === room.roomCode)"
              class="m2-repair-badge"
              title="存在未解决报修"
              >🔧 有报修</span
            >
          </div>
          <div
            class="m2-hourly-grid"
            :aria-label="`${room.roomCode}逐小时状态`"
          >
            <button
              v-for="(slot, hour) in room.slots"
              :key="slot.startsAt"
              type="button"
              :class="[
                'm2-hour-slot',
                `is-${slot.status.toLowerCase()}`,
                { 'is-selected': isSelected(room, hour) },
              ]"
              :disabled="!selectable(slot) || hour === 23 || busy"
              :aria-label="`${String(hour).padStart(2, '0')}:00–${String(hour + 1).padStart(2, '0')}:00，${slotText(slot)}`"
              :title="slotText(slot)"
              @click="selectSlot(room, hour)"
            >
              <strong>{{ String(hour).padStart(2, "0") }}:00</strong
              ><small>{{ slotText(slot) }}</small>
            </button>
          </div>
        </article>
      </div>
      <div v-if="result.total > result.pageSize" class="m2-actions">
        <el-button
          :disabled="result.page <= 1 || busy"
          @click="search(result.page - 1)"
          >上一页</el-button
        ><span>第 {{ result.page }} 页</span>
        <el-button
          :disabled="result.page * result.pageSize >= result.total || busy"
          @click="search(result.page + 1)"
          >下一页</el-button
        >
      </div>
      <section
        v-if="selectedRoom && selection"
        class="m2-panel"
        aria-label="已选时段"
      >
        <h2>已选时段</h2>
        <p>
          {{ selectedRoom.buildingName }}（{{ selectedRoom.buildingCode }}）·
          {{ selectedRoom.roomCode }} ·
          {{ String(selection.startHour).padStart(2, "0") }}:00–{{
            String(selection.endHour).padStart(2, "0")
          }}:00 · {{ selection.endHour - selection.startHour }} 小时
        </p>
        <div v-if="selectedPending.length" class="m2-warning">
          <p>
            所选时段包含其他整教室申请待审批的小时；你仍可提交，最终同一时段只能有一份整教室预约生效。
          </p>
          <ul>
            <li v-for="slot in selectedPending" :key="slot.startsAt">
              {{ displayTime(slot.startsAt) }}–{{ displayTime(slot.endsAt) }}
            </li>
          </ul>
        </div>
        <div v-if="selectedFaults.length" class="m2-warning">
          <p>该教室有未解决报修，报修默认不影响申请：</p>
          <ul>
            <li
              v-for="fault in selectedFaults"
              :key="`${fault.roomCode}:${fault.reportedAt}:${fault.faultSummary}`"
            >
              {{ fault.faultSummary }}（{{ displayTime(fault.reportedAt) }}）
            </li>
          </ul>
        </div>
        <el-button
          type="primary"
          :disabled="
            !access.permissions.includes('m2:application:create') ||
            !access.permissions.includes('m2:application:self:read') ||
            busy
          "
          @click="apply(selectedRoom)"
          >申请整间教室</el-button
        >
      </section>
    </template>
    <p v-else-if="!busy && !error" class="m2-muted">
      选择日期和教学楼后，点击“查询教室”。
    </p>
  </section>
</template>
