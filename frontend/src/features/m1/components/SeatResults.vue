<script setup lang="ts">
import type { SeatAvailability } from "../types";

defineProps<{
  seats: SeatAvailability[];
  searched: boolean;
  loading: boolean;
  bookingSeatCode: string | null;
  preferredSeatCode: string;
  canBook: boolean;
}>();
const emit = defineEmits<{ book: [seatCode: string] }>();

const outletLabels = {
  NONE: "无插座",
  FIXED: "固定插座",
  MOVABLE_RAIL: "移动插座轨道",
} as const;
</script>

<template>
  <section
    class="m1-card m1-results"
    aria-labelledby="m1-results-heading"
    :aria-busy="loading"
  >
    <div class="m1-card-heading">
      <div>
        <h2 id="m1-results-heading">可预约座位</h2>
        <p class="muted" :role="loading ? 'status' : undefined">
          {{
            loading
              ? "正在查找开放时段和占用情况…"
              : `${seats.length} 个可用座位`
          }}
        </p>
      </div>
    </div>
    <p
      v-if="searched && !loading && seats.length === 0"
      class="muted"
      role="status"
    >
      当前条件下没有可预约座位，可以调整日期、时段或筛选条件再试。
    </p>
    <ul v-else-if="seats.length" class="m1-seat-results">
      <li v-for="seat in seats" :key="seat.seatCode" class="m1-seat-card">
        <div>
          <strong>{{ seat.seatCode }}</strong>
          <span
            v-if="seat.seatCode === preferredSeatCode"
            class="m1-booking-status"
          >
            原座位优先
          </span>
          <p class="muted">
            {{ seat.roomName }} · {{ seat.roomCode }} ·
            {{ outletLabels[seat.outletType] }}
          </p>
        </div>
        <button
          v-if="canBook"
          type="button"
          class="m1-primary-button"
          :disabled="loading || bookingSeatCode !== null"
          :aria-label="`预约座位 ${seat.seatCode}`"
          @click="emit('book', seat.seatCode)"
        >
          {{ bookingSeatCode === seat.seatCode ? "正在预约…" : "预约" }}
        </button>
      </li>
    </ul>
    <p v-else-if="!searched" class="muted">选择日期和时段后开始查询。</p>
  </section>
</template>
