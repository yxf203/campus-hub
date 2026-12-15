<script setup lang="ts">
import { computed, onMounted, reactive, ref } from "vue";
import { useRoute, useRouter } from "vue-router";
import axios from "axios";
import {
  findClassrooms,
  findClassroomsHourly,
  getFaultAdvisories,
  getApplication,
  recoverApplication,
  submitApplication,
} from "../api";
import {
  displayTime,
  isUuid,
  reasonLabels,
  resourceLabels,
  statusLabels,
} from "../helpers";
import { useM2Access } from "../store";
import { errorMessage } from "../../../shared/api/client";
import {
  confirmReservation,
  reservationTime,
} from "../../../shared/confirmReservation";
import type {
  ApplicationInput,
  ApplicationReceipt,
  AvailabilityConflict,
  FaultAdvisory,
} from "../types";
import "../m2.css";
const route = useRoute();
const router = useRouter();
const access = useM2Access();
type ApplicationRoom = {
  roomCode: string;
  name: string;
  availability: "AVAILABLE" | "UNAVAILABLE";
  reasons: string[];
  maxAttendees: number | null;
  buildingCode?: string;
  buildingName?: string;
  pendingApplications: { startsAt: string; endsAt: string }[];
};
function textQuery(key: string) {
  return typeof route.query[key] === "string"
    ? (route.query[key] as string)
    : "";
}
const input = reactive<ApplicationInput>({
  roomCode: textQuery("roomCode"),
  startsAt: textQuery("startsAt"),
  endsAt: textQuery("endsAt"),
  activityName: "",
  purpose: "",
  expectedAttendees: Number(textQuery("attendees")) || 1,
  remarks: "",
});
const room = ref<ApplicationRoom | null>(null);
const roomFaults = ref<FaultAdvisory[]>([]);
const repairUnavailable = ref(false);
const conflicts = ref<AvailabilityConflict[]>([]);
const receipt = ref<ApplicationReceipt | null>(null);
const busy = ref(false);
const reviewing = ref(false);
const error = ref("");
const unknown = ref(false);
const loading = ref(true);
const confirmed = ref(false);
const key = ref("");
const pendingInput = ref<ApplicationInput | null>(null);
const canCreate = computed(() =>
  access.permissions.includes("m2:application:create"),
);
const validWindow = computed(
  () =>
    Number.isFinite(Date.parse(input.startsAt)) &&
    Number.isFinite(Date.parse(input.endsAt)),
);
async function showReceipt(value: ApplicationReceipt) {
  receipt.value = value;
  unknown.value = false;
  error.value = "";
  await router.replace({
    path: "/app/m2/apply",
    query: { applicationId: value.applicationId },
  });
}
async function checkRoom() {
  if (!input.roomCode || !validWindow.value) {
    error.value = "请从教室查询页选择教室和时段后进入。";
    return;
  }
  const buildingCode = textQuery("buildingCode");
  const date = textQuery("date") || input.startsAt.slice(0, 10);
  if (buildingCode === "JA" || buildingCode === "JB") {
    const result = await findClassroomsHourly({
      date,
      buildingCode,
      roomCode: input.roomCode,
      expectedAttendees: input.expectedAttendees,
    });
    const selected = result.items.find(
      (item) => item.roomCode === input.roomCode,
    );
    if (!selected) {
      room.value = null;
      error.value = "教室不存在或不在您的可申请范围内。";
      return;
    }
    const selectedStart = Date.parse(input.startsAt);
    const selectedEnd = Date.parse(input.endsAt);
    const overlapping = selected.slots.filter(
      (slot) =>
        Date.parse(slot.startsAt) < selectedEnd &&
        Date.parse(slot.endsAt) > selectedStart,
    );
    const reasons = [
      ...new Set(
        overlapping
          .flatMap((slot) => slot.reasonCodes)
          .filter((code) => code !== "PENDING_APPLICATION"),
      ),
    ];
    const blocked = overlapping.some(
      (slot) => slot.status === "BOOKED" || slot.status === "UNAVAILABLE",
    );
    const pendingApplications = overlapping
      .filter((slot) => slot.status === "PENDING_APPLICATION")
      .flatMap((slot) => slot.pendingApplications)
      .filter(
        (item, index, all) =>
          all.findIndex(
            (other) =>
              other.startsAt === item.startsAt && other.endsAt === item.endsAt,
          ) === index,
      );
    room.value = {
      roomCode: selected.roomCode,
      name: selected.roomName,
      availability: blocked ? "UNAVAILABLE" : "AVAILABLE",
      reasons,
      maxAttendees: selected.maxAttendees,
      buildingCode: selected.buildingCode,
      buildingName: selected.buildingName,
      pendingApplications,
    };
  } else {
    const result = await findClassrooms({
      roomCode: input.roomCode,
      startsAt: input.startsAt,
      endsAt: input.endsAt,
      pageSize: 1,
    });
    const selected = result.items[0];
    room.value = selected ? { ...selected, pendingApplications: [] } : null;
    if (!room.value) error.value = "教室不存在或不在您的可申请范围内。";
  }
  if (room.value) {
    try {
      roomFaults.value = await getFaultAdvisories([room.value.roomCode]);
      repairUnavailable.value = false;
    } catch {
      roomFaults.value = [];
      repairUnavailable.value = true;
    }
  }
}
async function recover() {
  if (!isUuid(key.value)) {
    error.value = "提交标识无效，请核对地址。";
    return;
  }
  busy.value = true;
  error.value = "";
  try {
    await showReceipt(await recoverApplication(key.value));
  } catch (e) {
    error.value =
      axios.isAxiosError(e) && e.response?.status === 404
        ? "暂未查到回执，不代表原请求一定失败。请稍后再次查询，或使用原标识安全重试；不要重新创建申请。"
        : errorMessage(e);
  } finally {
    busy.value = false;
  }
}
async function send() {
  if (busy.value || reviewing.value || !canCreate.value) return;
  error.value = "";
  conflicts.value = [];
  const newSubmission = !pendingInput.value;
  if (!pendingInput.value) {
    if (
      !confirmed.value ||
      !input.activityName.trim() ||
      !input.purpose.trim() ||
      !Number.isSafeInteger(input.expectedAttendees) ||
      input.expectedAttendees < 1 ||
      !room.value?.maxAttendees ||
      input.expectedAttendees > room.value.maxAttendees
    ) {
      error.value = "请完整填写活动名称、用途和有效人数，并确认申请规则。";
      return;
    }
    key.value = crypto.randomUUID();
    pendingInput.value = {
      ...input,
      activityName: input.activityName.trim(),
      purpose: input.purpose.trim(),
      remarks: input.remarks.trim(),
    };
  }
  reviewing.value = true;
  try {
    const draft = pendingInput.value!;
    const accepted = await confirmReservation("确认整教室申请", [
      `教室：${room.value?.name ?? draft.roomCode}（${draft.roomCode}）`,
      `教学楼：${room.value?.buildingName && room.value.buildingCode ? `${room.value.buildingName}（${room.value.buildingCode}）` : "楼宇信息暂不可用"}`,
      `开始：${reservationTime(draft.startsAt)}`,
      `结束：${reservationTime(draft.endsAt)}（北京时间）`,
      `时长：${(Date.parse(draft.endsAt) - Date.parse(draft.startsAt)) / 3600000} 小时`,
      `活动名称：${draft.activityName}`,
      `申请用途：${draft.purpose}`,
      `预计人数：${draft.expectedAttendees} 人`,
      `备注：${draft.remarks || "无"}`,
      ...(room.value?.pendingApplications.map(
        (item) =>
          `已有其他申请待审：${displayTime(item.startsAt)}–${displayTime(item.endsAt)}（你仍可提交）`,
      ) ?? []),
      ...roomFaults.value.map((item) => `未解决报修：${item.faultSummary}`),
      ...(repairUnavailable.value
        ? [
            "报修信息暂时无法查询，当前报修状态未知；可继续申请，提交不会因普通报修自动停用。",
          ]
        : []),
      "提交后进入审批，审批通过并完成资源确认后预约才最终成立。",
    ]);
    if (!accepted) {
      if (newSubmission) {
        pendingInput.value = null;
        key.value = "";
      }
      return;
    }
  } finally {
    reviewing.value = false;
  }
  busy.value = true;
  try {
    // Put only an opaque recovery key in the URL, never form data or credentials.
    await router.replace({
      path: "/app/m2/apply",
      query: { requestKey: key.value },
    });
    await showReceipt(await submitApplication(pendingInput.value!, key.value));
  } catch (e) {
    const status = axios.isAxiosError(e) ? e.response?.status : undefined;
    const code = axios.isAxiosError(e) ? e.response?.data?.code : undefined;
    if (status === 409 && code === "ROOM_UNAVAILABLE") {
      const payload = axios.isAxiosError(e) ? e.response?.data : undefined;
      conflicts.value = Array.isArray(payload?.conflicts)
        ? payload.conflicts
        : [];
      pendingInput.value = null;
      key.value = "";
      unknown.value = false;
      await router.replace({
        path: "/app/m2/apply",
        query: {
          roomCode: input.roomCode,
          buildingCode: textQuery("buildingCode"),
          buildingName: textQuery("buildingName"),
          date: textQuery("date"),
          startsAt: input.startsAt,
          endsAt: input.endsAt,
          attendees: input.expectedAttendees.toString(),
        },
      });
      try {
        await checkRoom();
      } catch {
        /* Keep the confirmed server conflict visible if refresh also fails. */
      }
      error.value = errorMessage(
        e,
        "所选时段已发生变化，请查看冲突并重新查询。",
      );
    } else if (
      status &&
      [400, 401, 403, 404, 409].includes(status) &&
      code !== "IDEMPOTENCY_CONFLICT"
    ) {
      pendingInput.value = null;
      key.value = "";
      unknown.value = false;
      await router.replace({
        path: "/app/m2/apply",
        query: {
          roomCode: input.roomCode,
          buildingCode: textQuery("buildingCode"),
          buildingName: textQuery("buildingName"),
          date: textQuery("date"),
          startsAt: input.startsAt,
          endsAt: input.endsAt,
        },
      });
    } else unknown.value = true;
    error.value = errorMessage(e);
  } finally {
    busy.value = false;
  }
}
onMounted(async () => {
  try {
    const id = textQuery("applicationId");
    const recovery = textQuery("requestKey");
    if (id) {
      if (!isUuid(id)) throw new Error("Invalid receipt identifier");
      await showReceipt(await getApplication(id));
    } else if (recovery) {
      key.value = recovery;
      unknown.value = true;
      await recover();
    } else await checkRoom();
  } catch (e) {
    error.value = errorMessage(
      e,
      "无法读取申请信息，请核对地址或重新查询教室。",
    );
  } finally {
    loading.value = false;
  }
});
</script>
<template>
  <section class="m2-page">
    <RouterLink to="/app/m2/classrooms">返回教室查询</RouterLink>
    <h1>整教室预约申请</h1>
    <p class="m2-note">
      提交后为“待审批”，不占用教室，也不取消个人预约。只有审批通过且资源确认成功后，教室才可使用。
    </p>
    <p v-if="loading" role="status">正在读取教室或申请回执…</p>
    <p v-if="error" role="alert" class="m2-error">{{ error }}</p>
    <section
      v-if="conflicts.length"
      class="m2-warning"
      aria-label="提交冲突时段"
    >
      <h2>请调整申请时段</h2>
      <ul>
        <li
          v-for="item in conflicts"
          :key="`${item.startsAt}:${item.endsAt}:${item.reasonCode}`"
        >
          {{ displayTime(item.startsAt) }}–{{ displayTime(item.endsAt) }}：{{
            reasonLabels[item.reasonCode] ?? item.reasonCode
          }}
        </li>
      </ul>
    </section>
    <section v-if="receipt" class="m2-panel" aria-label="申请回执">
      <h2>申请已提交</h2>
      <p role="status">
        {{ statusLabels[receipt.status] ?? receipt.status }} ·
        {{
          resourceLabels[receipt.resourceConfirmation] ??
          receipt.resourceConfirmation
        }}
      </p>
      <p class="m2-muted">
        请保存此页面地址或申请编号，供后续查询、审批与沟通使用。
      </p>
      <dl class="m2-receipt">
        <dt>申请编号</dt>
        <dd data-testid="application-number">{{ receipt.applicationNo }}</dd>
        <dt>申请人</dt>
        <dd>{{ receipt.applicant.displayNameSnapshot }}</dd>
        <dt>教室</dt>
        <dd>{{ receipt.roomNameSnapshot }}（{{ receipt.roomCode }}）</dd>
        <dt>使用时段</dt>
        <dd>
          {{ displayTime(receipt.startsAt) }} —
          {{ displayTime(receipt.endsAt) }}（北京时间）
        </dd>
        <dt>活动名称</dt>
        <dd>{{ receipt.activityName }}</dd>
        <dt>用途</dt>
        <dd>{{ receipt.purpose }}</dd>
        <dt>预计人数</dt>
        <dd>
          {{ receipt.expectedAttendees }} 人（提交时上限
          {{ receipt.maxAttendeesSnapshot }} 人）
        </dd>
        <dt>备注</dt>
        <dd>{{ receipt.remarks || "无" }}</dd>
        <dt>提交时间</dt>
        <dd>{{ displayTime(receipt.createdAt) }}</dd>
      </dl>
    </section>
    <section v-else-if="unknown" class="m2-panel" aria-label="提交结果待确认">
      <h2>提交结果待确认</h2>
      <p class="m2-warning">
        网络异常或重复请求导致结果未确认。请保留当前页面地址；原申请可能已经成功，勿再次创建新申请。
      </p>
      <p>
        提交标识：<code>{{ key }}</code>
      </p>
      <div class="m2-actions">
        <el-button :loading="busy" @click="recover">查询原申请结果</el-button
        ><el-button
          v-if="pendingInput && canCreate"
          type="primary"
          :loading="busy"
          @click="send"
          >使用原标识安全重试</el-button
        >
      </div>
    </section>
    <form v-else-if="!loading && room" class="m2-panel" @submit.prevent="send">
      <h2>
        {{
          room.buildingName
            ? `${room.buildingName}（${room.buildingCode}）· `
            : ""
        }}{{ room.name }}（{{ room.roomCode }}）
      </h2>
      <p v-if="validWindow">
        {{ displayTime(input.startsAt) }} —
        {{ displayTime(input.endsAt) }}（北京时间）
      </p>
      <p>申请人数上限：{{ room.maxAttendees ?? "未配置" }} 人</p>
      <ul v-if="room.availability !== 'AVAILABLE'" class="m2-reasons">
        <li v-for="reason in room.reasons" :key="reason">
          {{ reasonLabels[reason] ?? reason }}
        </li>
      </ul>
      <section
        v-if="room.pendingApplications.length"
        class="m2-warning"
        aria-label="其他申请待审批"
      >
        <p>
          所选时段有其他整教室申请待审批；仍可提交，最终同一时段只能有一份整教室预约生效。
        </p>
        <ul>
          <li
            v-for="item in room.pendingApplications"
            :key="`${item.startsAt}:${item.endsAt}`"
          >
            重叠时段：{{ displayTime(item.startsAt) }}–{{
              displayTime(item.endsAt)
            }}
          </li>
        </ul>
      </section>
      <section
        v-if="roomFaults.length"
        class="m2-warning"
        aria-label="教室报修信息"
      >
        <p>该教室有未解决报修，报修默认不影响申请：</p>
        <ul>
          <li
            v-for="item in roomFaults"
            :key="`${item.reportedAt}:${item.faultSummary}`"
          >
            {{ item.faultSummary }}（{{ displayTime(item.reportedAt) }}）
          </li>
        </ul>
      </section>
      <p v-else-if="repairUnavailable" class="m2-warning" role="status">
        报修信息暂时无法查询，当前状态未知；这不会阻止正常申请。
      </p>
      <p v-if="!canCreate" role="alert" class="m2-error">
        您没有提交申请的权限，请联系 M2 负责人。
      </p>
      <fieldset
        :disabled="
          busy || reviewing || !canCreate || room.availability !== 'AVAILABLE'
        "
      >
        <div class="m2-grid">
          <label class="m2-field m2-wide"
            >活动名称<input
              v-model="input.activityName"
              maxlength="120"
              required
              placeholder="请填写具体活动名称"
          /></label>
          <label class="m2-field"
            >预计人数<input
              v-model.number="input.expectedAttendees"
              type="number"
              min="1"
              :max="room.maxAttendees ?? 1"
              step="1"
              required
          /></label>
          <label class="m2-field m2-wide"
            >申请用途<textarea
              v-model="input.purpose"
              maxlength="1000"
              required
              placeholder="说明活动内容与使用教室的原因"
            />
          </label>
          <label class="m2-field m2-wide"
            >备注（可选）<textarea
              v-model="input.remarks"
              maxlength="1000"
              placeholder="其他需要审批人了解的信息"
            />
          </label>
        </div>
        <div class="m2-actions">
          <label
            ><input v-model="confirmed" type="checkbox" required />
            我已确认：提交不等于批准，不会提前占用教室。</label
          >
        </div>
        <div class="m2-actions">
          <el-button
            type="primary"
            native-type="submit"
            :loading="busy"
            :disabled="!confirmed"
            >提交申请</el-button
          >
        </div>
      </fieldset>
    </form>
  </section>
</template>
