<script setup lang="ts">
import { onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { errorMessage } from "../../../shared/api/client";
import { cancelBooking, getMyBookings } from "../api/booking";
import { listFaultAdvisories, type FaultAdvisory } from "../api/hourly";
import BookingCard from "../components/BookingCard.vue";
import { useM1Access } from "../store";
import { cancellationNotice } from "../cancellationNotice";
import type { Booking } from "../types";

const router = useRouter();
const m1 = useM1Access();
const bookings = ref<Booking[]>([]);
const loading = ref(false);
const busyId = ref<string | null>(null);
const error = ref("");
const success = ref("");
const faults = ref<FaultAdvisory[]>([]);
const faultUnavailable = ref(false);

async function load() {
  loading.value = true;
  error.value = "";
  try {
    bookings.value = await getMyBookings(false);
    try {
      faults.value = await listFaultAdvisories(
        bookings.value.map((item) => item.roomCode),
      );
      faultUnavailable.value = false;
    } catch {
      faultUnavailable.value = true;
    }
  } catch (cause) {
    error.value = errorMessage(cause, "预约信息暂时无法加载。");
  } finally {
    loading.value = false;
  }
}

async function cancel(id: string) {
  if (busyId.value) return;
  busyId.value = id;
  error.value = "";
  success.value = "";
  try {
    const updated = await cancelBooking(id);
    const previous = bookings.value.find((booking) => booking.id === id);
    bookings.value = bookings.value.filter((booking) => booking.id !== id);
    success.value = cancellationNotice(updated.endsAt, previous?.endsAt);
  } catch (cause) {
    error.value = errorMessage(cause, "取消失败，请刷新后重试。");
  } finally {
    busyId.value = null;
  }
}

function rebook(roomCode: string, seatCode: string) {
  void router.push({
    path: "/app/m1/search",
    query: { roomCode, preferredSeatCode: seatCode },
  });
}

onMounted(load);
</script>

<template>
  <section>
    <p class="eyebrow">M1 · MY BOOKINGS</p>
    <RouterLink to="/app" class="m1-text-button m1-button-link"
      >返回校园资源功能</RouterLink
    >
    <div class="m1-page-heading">
      <div>
        <h1>我的预约</h1>
        <p class="muted">只显示当前登录账号的预约。</p>
      </div>
      <RouterLink
        to="/app/m1/bookings/history"
        class="m1-secondary-button m1-button-link"
      >
        查看预约历史
      </RouterLink>
    </div>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="success" class="m1-success" role="status">{{ success }}</p>
    <p v-if="faultUnavailable" class="muted">
      当前房间的报修信息暂时无法查询。
    </p>
    <p v-if="loading" class="muted" role="status">正在加载预约…</p>
    <div v-else-if="bookings.length" class="m1-booking-list">
      <BookingCard
        v-for="booking in bookings"
        :key="booking.id"
        :booking="booking"
        :busy="busyId === booking.id"
        :faults="
          faults
            .filter((fault) => fault.roomCode === booking.roomCode)
            .map((fault) => fault.faultSummary)
        "
        :can-cancel="
          m1.user?.permissions.includes('m1:booking:self:cancel') ?? false
        "
        :can-check-in="
          m1.user?.permissions.includes('m1:booking:self:check-in') ?? false
        "
        :can-rebook="
          m1.user?.permissions.includes('m1:availability:read') &&
          m1.user.permissions.includes('m1:booking:create')
        "
        actions
        @cancel="cancel"
        @rebook="rebook"
      />
    </div>
    <section v-else class="m1-card">
      <h2>目前没有当前预约</h2>
      <p class="muted">可以先搜索座位，选择合适的日期和时段。</p>
      <RouterLink to="/app/m1/search" class="m1-primary-button m1-button-link">
        搜索座位
      </RouterLink>
    </section>
  </section>
</template>
