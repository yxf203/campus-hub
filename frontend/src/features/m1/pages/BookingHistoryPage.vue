<script setup lang="ts">
import WorkspacePageHeading from "../../../shared/components/WorkspacePageHeading.vue";
import { onMounted, ref } from "vue";
import { useRouter } from "vue-router";
import { errorMessage } from "../../../shared/api/client";
import { getMyBookings } from "../api/booking";
import BookingCard from "../components/BookingCard.vue";
import { useM1Access } from "../store";
import type { Booking } from "../types";

const router = useRouter();
const m1 = useM1Access();
const bookings = ref<Booking[]>([]);
const loading = ref(true);
const error = ref("");

onMounted(async () => {
  try {
    bookings.value = await getMyBookings(true);
  } catch (cause) {
    error.value = errorMessage(cause, "预约历史暂时无法加载。");
  } finally {
    loading.value = false;
  }
});

function rebook(roomCode: string, seatCode: string) {
  void router.push({
    path: "/app/m1/search",
    query: { roomCode, preferredSeatCode: seatCode },
  });
}
</script>

<template>
  <section>
    <p class="eyebrow">M1 · BOOKING HISTORY</p>
    <div class="m1-page-heading">
      <div>
        <WorkspacePageHeading>预约历史</WorkspacePageHeading>
        <p class="muted">已取消、已完成和未签到的记录。</p>
      </div>
      <RouterLink
        to="/app/m1/bookings"
        class="m1-secondary-button m1-button-link"
      >
        返回我的预约
      </RouterLink>
    </div>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="loading" class="muted" role="status">正在加载历史…</p>
    <div v-else-if="bookings.length" class="m1-booking-list">
      <BookingCard
        v-for="booking in bookings"
        :key="booking.id"
        :booking="booking"
        :can-rebook="
          m1.user?.permissions.includes('m1:availability:read') &&
          m1.user.permissions.includes('m1:booking:create')
        "
        actions
        @rebook="rebook"
      />
    </div>
    <section v-else class="m1-card">
      <h2>还没有历史记录</h2>
      <p class="muted">预约结束或取消后，会显示在这里。</p>
    </section>
  </section>
</template>
