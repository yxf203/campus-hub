<script setup lang="ts">
import { RouterLink } from "vue-router";
import type { Booking } from "../types";

defineProps<{
  booking: Booking;
  busy?: boolean;
  actions?: boolean;
  canCancel?: boolean;
  canCheckIn?: boolean;
  canRebook?: boolean;
  faults?: string[];
}>();
const emit = defineEmits<{
  cancel: [id: string];
  checkIn: [id: string];
  rebook: [roomCode: string, seatCode: string];
}>();

const statuses: Record<Booking["status"], string> = {
  RESERVED: "待使用",
  CHECKED_IN: "已签到",
  CANCELLED: "已取消",
  CANCELLED_EXTERNAL: "因场地调整取消",
  NO_SHOW: "未签到",
  COMPLETED: "已完成",
};

function formatTime(value: string) {
  return new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
  }).format(new Date(value));
}
</script>

<template>
  <article :id="`booking-${booking.id}`" class="m1-card m1-booking-card">
    <div class="m1-card-heading">
      <div>
        <h2 v-if="booking.seatCode.startsWith(booking.roomCode + '-')">
          {{ booking.seatCode }}
        </h2>
        <h2 v-else>{{ booking.roomCode }} · {{ booking.seatCode }}</h2>
        <p class="muted">
          {{ formatTime(booking.startsAt) }} – {{ formatTime(booking.endsAt) }}
        </p>
      </div>
      <span class="m1-booking-status">{{ statuses[booking.status] }}</span>
    </div>
    <p v-if="booking.checkedInAt" class="muted">
      签到时间：{{ formatTime(booking.checkedInAt) }}
    </p>
    <p v-if="booking.cancellationSource" class="muted">
      取消来源：{{ booking.cancellationSource }}
    </p>
    <div v-if="faults?.length" role="status">
      <strong
        >🔧 当前房间有报修{{
          booking.status === "RESERVED" || booking.status === "CHECKED_IN"
            ? "，预约仍有效"
            : ""
        }}</strong
      >
      <ul>
        <li v-for="fault in faults" :key="fault">{{ fault }}</li>
      </ul>
    </div>
    <div
      v-if="
        actions &&
        ((canCheckIn && booking.status === 'RESERVED') ||
          (canCancel &&
            (booking.status === 'RESERVED' ||
              booking.status === 'CHECKED_IN')) ||
          canRebook)
      "
      class="m1-booking-actions"
    >
      <RouterLink
        v-if="canCheckIn && booking.status === 'RESERVED'"
        :to="`/app/m1/bookings/${encodeURIComponent(booking.id)}/check-in`"
        class="m1-secondary-button m1-button-link"
      >
        去签到
      </RouterLink>
      <button
        v-if="
          canCancel &&
          (booking.status === 'RESERVED' || booking.status === 'CHECKED_IN')
        "
        class="m1-secondary-button"
        type="button"
        :disabled="busy"
        @click="emit('cancel', booking.id)"
      >
        {{ busy ? "处理中…" : "取消预约" }}
      </button>
      <button
        v-if="canRebook"
        class="m1-text-button"
        type="button"
        @click="emit('rebook', booking.roomCode, booking.seatCode)"
      >
        再约一次
      </button>
    </div>
  </article>
</template>
