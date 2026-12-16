<script setup lang="ts">
import WorkspacePageHeading from "../../../shared/components/WorkspacePageHeading.vue";
import { computed, onMounted, ref } from "vue";
import { useRoute } from "vue-router";
import { errorMessage } from "../../../shared/api/client";
import { checkInBooking, getMyBookings } from "../api/booking";
import {
  loadDailyCheckInCode,
  shouldShowDailyCodePermissionNotice,
} from "../checkInCodeAccess";
import type { Booking, DailyCheckInCode } from "../types";

const route = useRoute();
const bookingId = computed(() => String(route.params.bookingId));
const booking = ref<Booking | null>(null);
const dailyCode = ref<DailyCheckInCode | null>(null);
const dailyCodePermissionDenied = ref(false);
const submittedCode = ref("");
const loading = ref(true);
const submitting = ref(false);
const error = ref("");
const success = ref("");

onMounted(async () => {
  try {
    const mine = await getMyBookings(false);
    booking.value = mine.find((item) => item.id === bookingId.value) ?? null;
    if (!booking.value) {
      error.value = "找不到这条当前预约，或它不属于当前账号。";
      return;
    }
    const codeResult = await loadDailyCheckInCode(booking.value.roomCode);
    dailyCode.value = codeResult.dailyCode;
    dailyCodePermissionDenied.value = codeResult.permissionDenied;
    if (codeResult.error) error.value = codeResult.error;
  } catch (cause) {
    error.value = errorMessage(cause, "签到信息暂时无法加载。");
  } finally {
    loading.value = false;
  }
});

async function submit() {
  if (!booking.value || submitting.value) return;
  submitting.value = true;
  error.value = "";
  success.value = "";
  try {
    booking.value = await checkInBooking(booking.value.id, submittedCode.value);
    success.value = "签到成功，祝你学习顺利。";
  } catch (cause) {
    error.value = errorMessage(cause, "签到失败，请确认签到码和预约时间。");
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <section>
    <p class="eyebrow">M1 · CHECK IN</p>
    <WorkspacePageHeading>预约签到</WorkspacePageHeading>
    <p v-if="loading" class="muted" role="status">正在核对预约和签到信息…</p>
    <template v-else-if="booking">
      <section class="m1-card m1-checkin-card">
        <h2>{{ booking.roomCode }} · {{ booking.seatCode }}</h2>
        <p class="muted">签到时段：开始前 15 分钟至开始后不足 15 分钟。</p>
        <div v-if="dailyCode" class="m1-daily-code" aria-label="房间每日签到码">
          <span
            >{{ dailyCode.roomCode }} · {{ dailyCode.localDate }} 签到码</span
          >
          <strong>{{ dailyCode.code }}</strong>
        </div>
        <p
          v-if="
            shouldShowDailyCodePermissionNotice(
              dailyCodePermissionDenied,
              booking.status === 'CHECKED_IN',
            )
          "
          class="muted"
        >
          当前账号没有查看房间每日签到码的权限，请向房间管理员获取签到码后输入。
        </p>
        <p v-if="error" class="form-error" role="alert">{{ error }}</p>
        <p v-if="success" class="m1-success" role="status">{{ success }}</p>
        <form class="m1-form" @submit.prevent="submit">
          <label class="m1-field">
            <span>输入房间每日签到码</span>
            <input
              v-model="submittedCode"
              inputmode="numeric"
              autocomplete="one-time-code"
              maxlength="6"
              pattern="[0-9]{6}"
              required
              :disabled="submitting || booking.status === 'CHECKED_IN'"
            />
          </label>
          <button
            type="submit"
            class="m1-primary-button"
            :disabled="submitting || booking.status === 'CHECKED_IN'"
          >
            {{
              booking.status === "CHECKED_IN"
                ? "已签到"
                : submitting
                  ? "正在签到…"
                  : "确认签到"
            }}
          </button>
        </form>
      </section>
    </template>
    <p v-if="!loading && !booking && error" class="form-error" role="alert">
      {{ error }}
    </p>
    <RouterLink to="/app/m1/bookings" class="m1-text-button m1-button-link">
      返回我的预约
    </RouterLink>
  </section>
</template>
