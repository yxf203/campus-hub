<script setup lang="ts">
import { computed, ref } from "vue";
import { useRoute } from "vue-router";
import { errorMessage } from "../../../shared/api/client";
import {
  confirmReservation,
  reservationTime,
} from "../../../shared/confirmReservation";
import {
  createBooking,
  listAvailableRooms,
  listAvailableSeats,
} from "../api/booking";
import AvailabilityFilters from "../components/AvailabilityFilters.vue";
import SeatResults from "../components/SeatResults.vue";
import { useM1Access } from "../store";
import type {
  Booking,
  RoomAvailability,
  SeatAvailability,
  SeatAvailabilityQuery,
} from "../types";

const rooms = ref<RoomAvailability[]>([]);
const seats = ref<SeatAvailability[]>([]);
const searched = ref(false);
const loading = ref(false);
const bookingSeatCode = ref<string | null>(null);
const error = ref("");
const success = ref("");
const lastQuery = ref<SeatAvailabilityQuery | null>(null);
const route = useRoute();
const m1 = useM1Access();
const preferredSeatCode = computed(() =>
  typeof route.query.preferredSeatCode === "string"
    ? route.query.preferredSeatCode
    : "",
);

async function loadAvailability(query: SeatAvailabilityQuery) {
  const baseQuery = {
    date: query.date,
    startsAt: query.startsAt,
    durationHours: query.durationHours,
  };
  const [availableRooms, availableSeats] = await Promise.all([
    listAvailableRooms(baseQuery),
    listAvailableSeats(query),
  ]);
  rooms.value = availableRooms;
  seats.value = preferredSeatCode.value
    ? [...availableSeats].sort(
        (left, right) =>
          Number(right.seatCode === preferredSeatCode.value) -
          Number(left.seatCode === preferredSeatCode.value),
      )
    : availableSeats;
  lastQuery.value = query;
  searched.value = true;
}

async function search(query: SeatAvailabilityQuery) {
  loading.value = true;
  error.value = "";
  success.value = "";
  try {
    await loadAvailability(query);
  } catch (cause) {
    error.value = errorMessage(cause, "座位信息暂时无法加载，请稍后重试。");
  } finally {
    loading.value = false;
  }
}

async function book(seatCode: string) {
  if (!lastQuery.value || bookingSeatCode.value || loading.value) return;
  const query = { ...lastQuery.value };
  bookingSeatCode.value = seatCode;
  error.value = "";
  success.value = "";
  let created: Booking | null = null;
  try {
    const startsAt = Date.parse(query.startsAt);
    const endsAt = new Date(
      startsAt + query.durationHours * 60 * 60 * 1000,
    ).toISOString();
    const seat = seats.value.find((item) => item.seatCode === seatCode);
    if (!seat) return;
    if (
      !(await confirmReservation("确认座位预约", [
        `教室：${seat.roomName}（${seat.roomCode}）`,
        `座位：${seatCode}`,
        `开始：${reservationTime(query.startsAt)}`,
        `结束：${reservationTime(endsAt)}`,
        `时长：${query.durationHours} 小时（北京时间）`,
        "请核对以上信息，确认后提交座位预约。",
      ]))
    )
      return;
    const booking = await createBooking({
      seatCode,
      startsAt: query.startsAt,
      endsAt,
    });
    created = booking;
    success.value = `预约成功：${seatCode}，预约编号 ${booking.id}。`;
    await loadAvailability(query);
  } catch (cause) {
    error.value = created
      ? "预约已成功，但座位列表刷新失败；请重新查询确认状态。"
      : errorMessage(cause, "预约失败，请检查时段后重试。");
  } finally {
    bookingSeatCode.value = null;
  }
}
</script>

<template>
  <section>
    <p class="eyebrow">M1 · STUDY SEAT RESERVATION</p>
    <h1>搜索并预约座位</h1>
    <p class="muted">房间开放时间、院系限制和实时占用都由 M1 服务端校验。</p>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="success" class="m1-success" role="status">{{ success }}</p>
    <AvailabilityFilters :rooms="rooms" :loading="loading" @search="search" />
    <SeatResults
      :seats="seats"
      :searched="searched"
      :loading="loading"
      :booking-seat-code="bookingSeatCode"
      :preferred-seat-code="preferredSeatCode"
      :can-book="m1.user?.permissions.includes('m1:booking:create') ?? false"
      @book="book"
    />
  </section>
</template>
