<script setup lang="ts">
import WorkspacePageHeading from "../../../shared/components/WorkspacePageHeading.vue";
import { computed, h, onBeforeUnmount, onMounted, ref, watch } from "vue";
import { useRoute } from "vue-router";
import axios from "axios";
import { ElMessageBox } from "element-plus";
import { errorMessage } from "../../../shared/api/client";
import { reservationTime } from "../../../shared/confirmReservation";
import { createBooking } from "../api/booking";
import {
  listBuildings,
  listDayRisks,
  listFaultAdvisories,
  getRiskSnapshot,
  listHourlyRooms,
  listSeatMap,
  type Building,
  type FaultAdvisory,
  type HourlyRoom,
  type HourlyRooms,
  type HourlySlot,
  type RiskWindow,
  type SeatMap,
} from "../api/hourly";
import { slotTone } from "../hourlySelection";
import { chooseHour, type HourSelection } from "../../../shared/hourSelection";
import HourButton from "../../../shared/components/HourButton.vue";
import HourSelectionHint from "../../../shared/components/HourSelectionHint.vue";
import { useM1Access } from "../store";

const route = useRoute();
const access = useM1Access();
const tomorrow = new Date(Date.now() + 8 * 60 * 60 * 1000);
tomorrow.setUTCDate(tomorrow.getUTCDate() + 1);
const date = ref(tomorrow.toISOString().slice(0, 10));
const building = ref("");
const buildings = ref<Building[]>([]);
const result = ref<HourlyRooms | null>(null);
const selection = ref<HourSelection | null>(null);
const seatMap = ref<SeatMap | null>(null);
const selectedSeat = ref("");
const outlet = ref("");
const faults = ref<FaultAdvisory[]>([]);
const faultUnavailable = ref(false);
const risks = ref<Record<string, RiskWindow[]>>({});
const riskUnavailable = ref(false);
const busy = ref(false);
const seatsBusy = ref(false);
const booking = ref(false);
const error = ref("");
const success = ref("");
let roomRequest: AbortController | null = null;
let seatRequest: AbortController | null = null;

const selectedRoom = computed(() =>
  result.value?.rooms.find(
    (room) => room.roomCode === selection.value?.roomCode,
  ),
);
const filteredSeats = computed(
  () =>
    seatMap.value?.seats.filter(
      (seat) => !outlet.value || seat.outletType === outlet.value,
    ) ?? [],
);
const canBook = computed(
  () => access.user?.permissions.includes("m1:booking:create") ?? false,
);
const preferredSeat = computed(() =>
  typeof route.query.preferredSeatCode === "string"
    ? route.query.preferredSeatCode
    : "",
);

function hourText(hour: number) {
  return `${String(hour).padStart(2, "0")}:00`;
}
function time(hour: number, selectedDate = date.value) {
  return `${selectedDate}T${hourText(hour)}:00+08:00`;
}
function slotText(slot: HourlySlot) {
  if (!slot.available) return slot.reason ?? "不可预约";
  if (!slot.selectable) return "已满";
  return `余 ${slot.availableSeats} / ${slot.totalSeats} 座`;
}
function hasRisk(roomCode: string, hour: number) {
  const start = Date.parse(time(hour));
  const end = start + 60 * 60 * 1000;
  return (risks.value[roomCode] ?? []).some(
    (risk) =>
      Date.parse(risk.startsAt) < end && Date.parse(risk.endsAt) > start,
  );
}
function isSelected(roomCode: string, hour: number) {
  return (
    selection.value?.roomCode === roomCode &&
    hour >= selection.value.start &&
    hour < selection.value.end
  );
}
function select(room: HourlyRoom, hour: number) {
  if (!result.value) return;
  const choice = chooseHour(
    selection.value,
    room.roomCode,
    hour,
    room.slots,
    result.value.maxContinuousHours,
  );
  error.value = choice.error;
  selection.value = choice.selection;
}

async function loadRooms() {
  roomRequest?.abort();
  seatRequest?.abort();
  const request = new AbortController();
  roomRequest = request;
  result.value = null;
  selection.value = null;
  seatMap.value = null;
  selectedSeat.value = "";
  faults.value = [];
  faultUnavailable.value = false;
  risks.value = {};
  riskUnavailable.value = false;
  error.value = "";
  if (!date.value || !building.value) {
    busy.value = false;
    return;
  }
  busy.value = true;
  try {
    const data = await listHourlyRooms(
      date.value,
      building.value,
      request.signal,
    );
    if (request.signal.aborted) return;
    result.value = data;
    const [faultResult, riskResult] = await Promise.allSettled([
      listFaultAdvisories(
        data.rooms.map((room) => room.roomCode),
        request.signal,
      ),
      listDayRisks(date.value, building.value, request.signal),
    ]);
    if (request.signal.aborted) return;
    if (faultResult.status === "fulfilled") faults.value = faultResult.value;
    else if (!axios.isCancel(faultResult.reason)) faultUnavailable.value = true;
    if (riskResult.status === "fulfilled") risks.value = riskResult.value;
    else if (!axios.isCancel(riskResult.reason)) riskUnavailable.value = true;
  } catch (cause) {
    if (!axios.isCancel(cause))
      error.value = errorMessage(cause, "房间信息暂时无法查询，请重试。");
  } finally {
    if (roomRequest === request) busy.value = false;
  }
}

watch(selection, async (selected) => {
  seatRequest?.abort();
  seatMap.value = null;
  selectedSeat.value = "";
  if (!selected) return;
  const request = new AbortController();
  seatRequest = request;
  seatsBusy.value = true;
  try {
    const data = await listSeatMap(
      date.value,
      selected.roomCode,
      selected.start,
      selected.end - selected.start,
      request.signal,
    );
    if (!request.signal.aborted) seatMap.value = data;
  } catch (cause) {
    if (!axios.isCancel(cause))
      error.value = errorMessage(cause, "座位信息暂时无法查询，请重试。");
  } finally {
    if (seatRequest === request) seatsBusy.value = false;
  }
});

watch([date, building], () => {
  void loadRooms();
});
async function loadBuildings() {
  error.value = "";
  try {
    buildings.value = await listBuildings();
    buildings.value.push({
      buildingCode: "UNASSIGNED",
      buildingName: "未归楼的历史房间",
    });
    const previousRoom =
      typeof route.query.roomCode === "string" ? route.query.roomCode : "";
    if (previousRoom) {
      const matches = await Promise.all(
        buildings.value.map(async (item) => ({
          code: item.buildingCode,
          rooms: await listHourlyRooms(date.value, item.buildingCode),
        })),
      );
      building.value =
        matches.find((item) =>
          item.rooms.rooms.some((room) => room.roomCode === previousRoom),
        )?.code ??
        buildings.value[0]?.buildingCode ??
        "";
    } else building.value = buildings.value[0]?.buildingCode ?? "";
  } catch (cause) {
    error.value = errorMessage(cause, "教学楼信息暂时无法加载，请稍后重试。");
  }
}
onMounted(loadBuildings);
onBeforeUnmount(() => {
  roomRequest?.abort();
  seatRequest?.abort();
});

async function book() {
  if (
    !selection.value ||
    !selectedSeat.value ||
    !seatMap.value ||
    booking.value ||
    !canBook.value
  )
    return;
  const chosen = { ...selection.value };
  const seatCode = selectedSeat.value;
  const chosenDate = date.value;
  booking.value = true;
  error.value = "";
  success.value = "";
  try {
    const [risk, latestFaults] = await Promise.all([
      getRiskSnapshot(
        chosenDate,
        chosen.roomCode,
        chosen.start,
        chosen.end - chosen.start,
      ),
      listFaultAdvisories([chosen.roomCode]).then(
        (items) => ({ items, unavailable: false }),
        () => ({ items: [] as FaultAdvisory[], unavailable: true }),
      ),
    ]);
    const details = [
      `教学楼：${seatMap.value.buildingName ?? "未归楼"}`,
      `房间：${chosen.roomCode}`,
      `座位：${seatCode}`,
      `开始：${reservationTime(time(chosen.start, chosenDate))}`,
      `结束：${reservationTime(time(chosen.end, chosenDate))}`,
      `时长：${chosen.end - chosen.start} 小时（北京时间）`,
      ...latestFaults.items.map((fault) => `未解决报修：${fault.faultSummary}`),
      ...(latestFaults.unavailable
        ? ["报修信息暂时无法查询，当前状态未知。"]
        : []),
      ...risk.windows.map(
        (window) =>
          `${window.status === "APPROVED_AWAITING_RESOURCE_CONFIRMATION" ? "审批已通过，等待资源确认" : "有整教室申请正在审批"}：${reservationTime(window.startsAt)}–${reservationTime(window.endsAt)}。若整室占用生效，你的座位预约可能被取消。`,
      ),
    ];
    try {
      await ElMessageBox.confirm(
        h(
          "div",
          { style: { whiteSpace: "pre-wrap", lineHeight: "1.8" } },
          details.join("\n"),
        ),
        "确认座位预约",
        {
          confirmButtonText: risk.windows.length
            ? "我已了解风险，继续预约"
            : "确认预约",
          cancelButtonText: "返回修改",
          closeOnClickModal: false,
        },
      );
    } catch (cause) {
      if (cause === "cancel" || cause === "close") return;
      throw cause;
    }
    const input = {
      seatCode,
      startsAt: time(chosen.start, chosenDate),
      endsAt: time(chosen.end, chosenDate),
      riskConfirmationToken: risk.confirmationToken,
    };
    const created = await createBooking(input);
    success.value = `预约成功：${seatCode}，预约编号 ${created.id}。`;
    await loadRooms();
  } catch (cause) {
    error.value = errorMessage(cause, "预约失败，请刷新座位状态后重试。");
    if (axios.isAxiosError(cause) && cause.response?.status === 409) {
      try {
        seatMap.value = await listSeatMap(
          chosenDate,
          chosen.roomCode,
          chosen.start,
          chosen.end - chosen.start,
        );
        if (cause.response?.data?.code !== "M2_RISK_CONFIRMATION_REQUIRED")
          selectedSeat.value = "";
      } catch {
        seatMap.value = null;
      }
    }
  } finally {
    booking.value = false;
  }
}
</script>

<template>
  <section class="hourly-page">
    <WorkspacePageHeading flush>搜索并预约座位</WorkspacePageHeading>
    <p>选择日期和教学楼，再选择同一房间内连续的时段与座位。</p>
    <div class="m1-card hourly-filters">
      <label class="m1-field"
        >预约日期<input v-model="date" type="date" :disabled="booking"
      /></label>
      <label class="m1-field"
        >教学楼<select v-model="building" :disabled="booking">
          <option
            v-for="item in buildings"
            :key="item.buildingCode"
            :value="item.buildingCode"
          >
            {{ item.buildingName }}
          </option>
        </select></label
      >
      <button
        class="m1-secondary-button"
        type="button"
        :disabled="busy || booking"
        @click="building ? loadRooms() : loadBuildings()"
      >
        刷新
      </button>
    </div>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="success" class="m1-success" role="status">{{ success }}</p>
    <p v-if="faultUnavailable" class="muted">
      报修信息暂时无法查询，当前状态未知。
    </p>
    <p v-if="riskUnavailable" class="form-error" role="alert">
      暂时无法确认整教室申请情况，请刷新后重试。
    </p>
    <p v-if="busy" role="status">正在查询房间和时段…</p>
    <section v-if="result" class="m1-card">
      <h2>选择房间和连续时段</h2>
      <p class="legend">
        绿色 宽松 · 黄色 较忙 · 橙色 紧张 · 红色 已满 · 灰色 不可预约
      </p>
      <HourSelectionHint v-if="result.rooms.length" />
      <p v-else>该楼暂时没有可查看的房间。</p>
      <div v-for="room in result.rooms" :key="room.roomCode" class="room-row">
        <strong>{{ room.name }}（{{ room.roomCode }}）</strong>
        <span
          v-if="faults.some((fault) => fault.roomCode === room.roomCode)"
          class="fault-label"
        >
          🔧 有报修</span
        >
        <div class="hours" :aria-label="`${room.roomCode} 每小时可预约情况`">
          <HourButton
            v-for="slot in room.slots"
            :key="slot.hour"
            class="hour-slot"
            :label="`${hourText(slot.hour)}–${hourText(slot.hour + 1)}`"
            :tone="
              slotTone(slot.available, slot.availableSeats, slot.totalSeats)
            "
            :disabled="!slot.selectable || booking"
            :selected="isSelected(room.roomCode, slot.hour)"
            @click="select(room, slot.hour)"
          >
            {{ slotText(slot) }}
            <span v-if="hasRisk(room.roomCode, slot.hour)" class="risk-label"
              >有整教室申请</span
            >
          </HourButton>
        </div>
      </div>
    </section>
    <section v-if="selection" class="m1-card">
      <h2>选择座位</h2>
      <p>
        {{ selectedRoom?.name }} · {{ selection.roomCode }} ·
        {{ hourText(selection.start) }}–{{ hourText(selection.end) }} ·
        {{ selection.end - selection.start }} 小时
      </p>
      <label class="m1-field outlet-filter"
        >插座筛选<select v-model="outlet" @change="selectedSeat = ''">
          <option value="">不限</option>
          <option value="NONE">无插座</option>
          <option value="FIXED">固定插座</option>
          <option value="MOVABLE_RAIL">移动插座轨道</option>
        </select></label
      >
      <p v-if="seatsBusy" role="status">正在查询所选时段的座位…</p>
      <template v-else-if="seatMap">
        <p v-if="!seatMap.seats.some((seat) => seat.status === 'AVAILABLE')">
          所选时段没有全程可用的座位，请重选时段。
        </p>
        <div class="seat-grid">
          <button
            v-for="seat in filteredSeats"
            :key="seat.seatCode"
            type="button"
            class="seat"
            :class="[
              seat.status.toLowerCase(),
              { selected: selectedSeat === seat.seatCode },
            ]"
            :aria-label="`座位 ${seat.seatCode}，${seat.status === 'AVAILABLE' ? '可预约' : seat.status === 'OCCUPIED' ? '已占用' : seat.status === 'DISABLED' ? '停用' : '不可预约'}`"
            :disabled="seat.status !== 'AVAILABLE' || booking"
            :aria-pressed="selectedSeat === seat.seatCode"
            @click="selectedSeat = seat.seatCode"
          >
            <strong>{{
              seat.seatCode.startsWith(selection.roomCode + "-")
                ? seat.seatCode.slice(selection.roomCode.length + 1)
                : seat.seatCode
            }}</strong>
            <span>{{
              seat.outletType === "NONE"
                ? "无插座"
                : seat.outletType === "FIXED"
                  ? "🔌 固定插座"
                  : "🔌 移动插座轨道"
            }}</span>
            <span>{{
              seat.status === "AVAILABLE"
                ? "可预约"
                : seat.status === "OCCUPIED"
                  ? "已占用"
                  : seat.status === "DISABLED"
                    ? "停用"
                    : "不可预约"
            }}</span>
            <span v-if="seat.seatCode === preferredSeat">原预约座位</span>
          </button>
        </div>
        <button
          class="m1-primary-button"
          type="button"
          :disabled="
            !selectedSeat || !canBook || booking || busy || riskUnavailable
          "
          @click="book"
        >
          {{ booking ? "正在处理…" : "确认所选座位" }}
        </button>
      </template>
    </section>
  </section>
</template>

<style scoped>
.hourly-page {
  display: grid;
  gap: 1rem;
}
.hourly-filters {
  display: flex;
  flex-wrap: wrap;
  align-items: end;
  gap: 1rem;
}
.hourly-filters .m1-field {
  min-width: 12rem;
}
.legend,
.fault-label {
  font-size: 0.9rem;
}
.room-row {
  padding: 0.8rem 0;
  border-top: 1px solid var(--border, #d8e0e7);
}
.hours {
  display: flex;
  gap: var(--space-2);
  overflow-x: auto;
  padding: 0.6rem 3px;
}
.hour-slot {
  flex: 0 0 7.5rem;
  font-size: 13px;
}
.risk-label {
  display: block;
  font-weight: 600;
}
.seat {
  display: grid;
  gap: 0.25rem;
  padding: 0.55rem;
  border: 1px solid #aab7c4;
  border-radius: 0.4rem;
  text-align: left;
}
.seat:not(:disabled) {
  background: #e1f3e7;
  color: #184e2e;
}
.seat:disabled {
  background: #edf0f2;
  color: #56616a;
}
.seat.occupied:disabled {
  background: #f9dada;
  color: #792525;
}
.seat.disabled:disabled {
  background: #dfe3e6;
  color: #46515a;
}
.seat.selected {
  outline: 3px solid #245cb3;
  outline-offset: 1px;
}
.seat-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(min(6.8rem, 100%), 1fr));
  gap: 0.5rem;
  margin: 1rem 0;
}
.outlet-filter {
  max-width: 16rem;
}
</style>
