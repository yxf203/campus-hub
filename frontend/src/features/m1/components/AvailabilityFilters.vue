<script setup lang="ts">
import { ref } from "vue";
import { useRoute } from "vue-router";
import type {
  OutletType,
  RoomAvailability,
  SeatAvailabilityQuery,
} from "../types";

const props = defineProps<{ rooms: RoomAvailability[]; loading: boolean }>();
const emit = defineEmits<{ search: [query: SeatAvailabilityQuery] }>();
const route = useRoute();

function defaultSearchDate() {
  const shanghaiNow = new Date(Date.now() + 8 * 60 * 60 * 1000);
  shanghaiNow.setUTCDate(shanghaiNow.getUTCDate() + 1);
  return shanghaiNow.toISOString().slice(0, 10);
}

const date = ref(defaultSearchDate());
const startTime = ref("09:00");
const durationHours = ref(2);
const roomCode = ref(
  typeof route.query.roomCode === "string" ? route.query.roomCode : "",
);
const outletType = ref<"" | OutletType>("");

function submit() {
  emit("search", {
    date: date.value,
    startsAt: `${date.value}T${startTime.value}:00+08:00`,
    durationHours: durationHours.value,
    ...(roomCode.value ? { roomCode: roomCode.value } : {}),
    ...(outletType.value ? { outletType: outletType.value } : {}),
  });
}
</script>

<template>
  <form
    class="m1-card m1-form m1-filter-form"
    :aria-busy="props.loading"
    @submit.prevent="submit"
  >
    <div class="m1-form-heading">
      <h2>查询时间与条件</h2>
      <p class="muted">
        开始时间按 Asia/Shanghai 解释；预约前仍会由服务器重新核验。
      </p>
    </div>
    <div class="m1-filter-grid">
      <label class="m1-field">
        <span>预约日期</span>
        <input v-model="date" type="date" required :disabled="props.loading" />
      </label>
      <label class="m1-field">
        <span>开始时间</span>
        <input
          v-model="startTime"
          type="time"
          required
          :disabled="props.loading"
        />
      </label>
      <label class="m1-field">
        <span>连续时长（小时）</span>
        <input
          v-model.number="durationHours"
          type="number"
          min="1"
          max="24"
          step="1"
          required
          :disabled="props.loading"
        />
      </label>
      <label class="m1-field">
        <span>房间</span>
        <select v-model="roomCode" :disabled="props.loading">
          <option value="">所有可进入的房间</option>
          <option
            v-if="
              roomCode &&
              !props.rooms.some((room) => room.roomCode === roomCode)
            "
            :value="roomCode"
          >
            原预约房间（{{ roomCode }}）
          </option>
          <option
            v-for="room in props.rooms"
            :key="room.roomCode"
            :value="room.roomCode"
          >
            {{ room.name }}（余 {{ room.availableSeatCount }} 位）
          </option>
        </select>
      </label>
      <label class="m1-field">
        <span>插座</span>
        <select v-model="outletType" :disabled="props.loading">
          <option value="">不限</option>
          <option value="NONE">无插座</option>
          <option value="FIXED">固定插座</option>
          <option value="MOVABLE_RAIL">移动插座轨道</option>
        </select>
      </label>
    </div>
    <button type="submit" class="m1-primary-button" :disabled="props.loading">
      {{ props.loading ? "正在查询…" : "查询可用座位" }}
    </button>
  </form>
</template>
