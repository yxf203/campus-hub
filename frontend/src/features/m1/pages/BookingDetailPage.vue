<script setup lang="ts">
import WorkspacePageHeading from "../../../shared/components/WorkspacePageHeading.vue";
import { ref, watch } from "vue";
import { useRoute } from "vue-router";
import { errorMessage } from "../../../shared/api/client";
import { getBooking } from "../api/booking";
import { listFaultAdvisories, type FaultAdvisory } from "../api/hourly";
import BookingCard from "../components/BookingCard.vue";
import { useM1Access } from "../store";
import type { Booking } from "../types";

const route = useRoute();
const access = useM1Access();
const booking = ref<Booking | null>(null);
const faults = ref<FaultAdvisory[]>([]);
const loading = ref(false);
const faultError = ref(false);
const error = ref("");
let request = 0;

async function load() {
  const current = ++request;
  booking.value = null;
  faults.value = [];
  faultError.value = false;
  error.value = "";
  loading.value = true;
  try {
    const item = await getBooking(String(route.params.bookingId));
    if (current !== request) return;
    booking.value = item;
    try {
      const data = await listFaultAdvisories([item.roomCode]);
      if (current === request) faults.value = data;
    } catch {
      if (current === request) faultError.value = true;
    }
  } catch (cause) {
    if (current === request)
      error.value = errorMessage(cause, "预约详情暂时无法加载。");
  } finally {
    if (current === request) loading.value = false;
  }
}

watch(
  () => route.params.bookingId,
  () => void load(),
  { immediate: true },
);
</script>

<template>
  <section>
    <WorkspacePageHeading>预约详情</WorkspacePageHeading>
    <p v-if="loading" role="status">正在加载预约详情…</p>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="faultError" class="muted">报修信息暂时无法查询，当前状态未知。</p>
    <BookingCard
      v-if="booking"
      :booking="booking"
      :faults="faults.map((f) => f.faultSummary)"
    />
    <p
      v-if="
        booking?.status === 'RESERVED' &&
        access.user?.permissions.includes('m1:booking:self:check-in')
      "
    >
      <RouterLink :to="`/app/m1/bookings/${booking.id}/check-in`"
        >前往本人签到页</RouterLink
      >
    </p>
    <p>
      <RouterLink to="/app/m1/bookings">我的预约</RouterLink> ·
      <RouterLink to="/app/m1/bookings/history">预约历史</RouterLink>
    </p>
  </section>
</template>
