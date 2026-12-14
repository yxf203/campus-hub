<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { ElMessageBox, ElMessage, ElTag } from "element-plus";
import "element-plus/es/components/message-box/style/css";
import "element-plus/es/components/message/style/css";
import "element-plus/es/components/tag/style/css";
import { api, errorMessage } from "../../shared/api/client";
import { useIdentity } from "../identity/store";
import RoomFaults from "./RoomFaults.vue";
import {
  roomLabel,
  label,
  actionLabel,
  progress,
  statusTone,
  time,
  withdrawApplication,
  type ApprovalDetail,
} from "./api";
const route = useRoute(),
  identity = useIdentity();
const own = computed(() => !!route.params.applicationId);
const now = ref(Date.now());
const clock = window.setInterval(() => {
  now.value = Date.now();
}, 1000);
onUnmounted(() => window.clearInterval(clock));
const data = ref<ApprovalDetail | null>(null),
  busy = ref(false),
  error = ref(""),
  comment = ref("");
const actionable = computed(
  () =>
    !own.value &&
    data.value?.application.task_status === "PENDING" &&
    data.value.application.task_level ===
      data.value.application.current_level &&
    data.value.application.approval_status === "PENDING_REVIEW" &&
    identity.user?.permissions.includes("m2:approval:decide") &&
    new Date(data.value.application.task_deadline ?? "").getTime() > now.value,
);
const withdrawable = computed(
  () =>
    own.value &&
    data.value?.application.can_withdraw &&
    data.value.application.approval_status === "PENDING_REVIEW" &&
    (!data.value.application.flow_configured ||
      data.value.application.current_level === 1) &&
    new Date(data.value.application.starts_at).getTime() > now.value &&
    (data.value.application.approval_status !== "PENDING_REVIEW" ||
      !data.value.application.flow_configured ||
      new Date(data.value.application.deadline_at ?? "").getTime() > now.value),
);
const path = computed(() =>
  own.value
    ? `/m2/approval/applications/${route.params.applicationId}`
    : `/m2/approval/tasks/${route.params.taskId}`,
);
let last: { payload: string; key: string } | null = null;
let loadGeneration = 0;
const detailVersion = ref(0);
let withdrawalKey: string | null = null;
async function load() {
  const generation = ++loadGeneration;
  const targetPath = path.value;
  busy.value = true;
  error.value = "";
  try {
    const response = (await api.get<ApprovalDetail>(targetPath)).data;
    if (generation === loadGeneration && targetPath === path.value) {
      data.value = response;
      detailVersion.value++;
    }
  } catch (e) {
    if (generation === loadGeneration) {
      error.value = errorMessage(e);
      data.value = null;
    }
  } finally {
    if (generation === loadGeneration) busy.value = false;
  }
}
async function decide(decision: string) {
  const targetPath = path.value;
  error.value = "";
  const opinion = comment.value.trim();
  if (opinion.length > 1000 || (decision === "REJECTED" && !opinion)) {
    error.value = "驳回须填写原因，意见最多1000字。";
    return;
  }
  try {
    await ElMessageBox.confirm(
      decision === "REJECTED"
        ? "确认驳回？此操作将终止整条审批流程。"
        : "确认通过本级审批？",
      "确认审批",
      { confirmButtonText: "确认提交", cancelButtonText: "取消" },
    );
  } catch {
    return;
  }
  if (path.value !== targetPath || !actionable.value || busy.value) return;
  busy.value = true;
  const payload = JSON.stringify([decision, opinion]);
  if (last?.payload !== payload) last = { payload, key: crypto.randomUUID() };
  try {
    const result = (
      await api.post<ApprovalDetail>(`${targetPath}/decision`, {
        decision,
        comment: opinion,
        requestId: last.key,
      })
    ).data;
    window.dispatchEvent(new Event("notifications-changed"));
    if (path.value !== targetPath) return;
    data.value = result;
    detailVersion.value++;
    comment.value = "";
  } catch (e) {
    if (path.value !== targetPath) return;
    await load();
    if (path.value === targetPath) error.value = errorMessage(e);
  } finally {
    if (path.value === targetPath) busy.value = false;
  }
}
watch(
  path,
  () => {
    data.value = null;
    comment.value = "";
    last = null;
    withdrawalKey = null;
    load();
  },
  { immediate: true },
);
async function withdraw() {
  if (!withdrawable.value || !data.value || busy.value) return;
  const id = data.value.application.application_id;
  const targetPath = path.value;
  try {
    await ElMessageBox.confirm(
      "仅第一级尚未通过时可以撤回。确认撤回此申请？撤回后审批流程将终止。",
      "确认撤回",
      { confirmButtonText: "确认撤回", cancelButtonText: "取消" },
    );
  } catch {
    return;
  }
  if (path.value !== targetPath) return;
  busy.value = true;
  error.value = "";
  withdrawalKey ??= crypto.randomUUID();
  try {
    const response = await withdrawApplication(id, withdrawalKey);
    window.dispatchEvent(new Event("notifications-changed"));
    if (path.value === targetPath) data.value = response;
    ElMessage.success(
      response.application.approval_status === "WITHDRAWN"
        ? "申请已撤回"
        : "撤回已提交，正在等待资源释放确认",
    );
  } catch (e) {
    if (path.value !== targetPath) return;
    await load();
    if (path.value === targetPath) error.value = errorMessage(e);
  } finally {
    if (path.value === targetPath) busy.value = false;
  }
}
const resourceLabels: Record<string, string> = {
  NOT_REQUESTED: "尚未占用",
  PENDING: "等待占用确认",
  UNKNOWN: "确认结果未知，正在重试",
  CONFIRMED: "整室占用已确认",
  CONFLICT: "占用冲突",
  RELEASE_PENDING: "等待释放确认",
  RELEASED: "占用已释放",
};
</script>
<template>
  <section>
    <h1>{{ own ? "申请详情" : "审批处理" }}</h1>
    <div class="detail-actions">
      <RouterLink
        :to="own ? '/app/m2/approval/applications' : '/app/m2/approval/tasks'"
        >返回{{ own ? "申请列表" : "待办列表" }}</RouterLink
      >
      <el-button :loading="busy" @click="load">刷新状态</el-button>
    </div>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <div v-if="data" class="approval-detail">
      <h2>{{ data.application.activity_name }}</h2>
      <dl>
        <dt>申请编号</dt>
        <dd>{{ data.application.application_no }}</dd>
        <dt>申请人</dt>
        <dd>{{ data.application.applicant_name_snapshot }}</dd>
        <dt>教室</dt>
        <dd>
          {{ roomLabel(data.application) }}
        </dd>
        <dt>使用时段</dt>
        <dd>
          {{ time(data.application.starts_at) }} —
          {{ time(data.application.ends_at) }}
        </dd>
        <dt>用途</dt>
        <dd>{{ data.application.purpose }}</dd>
        <dt>人数</dt>
        <dd>{{ data.application.expected_attendees }}</dd>
        <dt>备注</dt>
        <dd>{{ data.application.remarks || "无" }}</dd>
        <dt>提交时间</dt>
        <dd>{{ time(data.application.submitted_at) }}</dd>
        <dt>当前进度</dt>
        <dd role="status">
          <el-tag :type="statusTone(data.application.approval_status)">{{
            progress(
              data.application.approval_status,
              data.application.current_level,
              data.application.termination_kind,
            )
          }}</el-tag>
        </dd>
        <dt>审批截止</dt>
        <dd>
          {{
            time(data.application.deadline_at ?? data.application.task_deadline)
          }}
        </dd>
        <dt>资源状态</dt>
        <dd>
          <el-tag :type="statusTone(data.application.resource_state)">{{
            resourceLabels[
              data.application.resource_state ?? "NOT_REQUESTED"
            ] ?? "等待确认"
          }}</el-tag>
        </dd>
      </dl>
      <RoomFaults
        :key="detailVersion"
        :room-code="data.application.room_code"
      />
      <section v-if="data.application.closure_reason" aria-label="终止说明">
        <h2>撤回或终止说明</h2>
        <p>{{ data.application.closure_reason }}</p>
        <p v-if="data.application.closed_at">
          完成时间：{{ time(data.application.closed_at) }}
        </p>
      </section>
      <p
        v-if="own && data.application.approval_status === 'CANCELLING'"
        role="status"
      >
        撤回或终止已进入处理，资源释放尚未确认，请稍后刷新。确认前不会显示为已撤回。
      </p>
      <p v-if="data.application.approval_status === 'CONFIRMING'">
        两级审批均已通过。整室占用尚未确认，申请暂未最终生效。
      </p>
      <p v-if="data.application.last_error" role="status">
        {{ data.application.last_error }}
      </p>
      <h2>审批步骤</h2>
      <p
        v-if="
          !data.steps.length && data.application.approval_status === 'WITHDRAWN'
        "
      >
        申请在进入审批流程前已撤回。
      </p>
      <p v-else-if="!data.steps.length">
        尚未配置审批流程，申请已保存。请联系管理员配置；符合条件时仍可撤回。
      </p>
      <ol aria-label="审批步骤">
        <li v-for="step in data.steps" :key="step.id">
          第 {{ step.level }} 级 · {{ step.approver_name }} ·
          <el-tag :type="statusTone(step.status)">{{
            label(step.status)
          }}</el-tag>
          · 截止 {{ time(step.deadline_at) }}
          <span v-if="step.resolved_at">
            · 处理时间 {{ time(step.resolved_at) }}</span
          >
        </li>
      </ol>
      <h2>审批历史</h2>
      <ol aria-label="审批历史">
        <li v-for="(item, index) in data.history" :key="index">
          {{ time(item.created_at) }} · {{ item.actor_name || "系统"
          }}<span v-if="item.level"> · 第 {{ item.level }} 级</span> ·
          <el-tag :type="statusTone(item.action)">{{
            actionLabel(item.action)
          }}</el-tag>
          <p>{{ item.comment || "未填写意见" }}</p>
        </li>
      </ol>
      <form v-if="actionable" @submit.prevent="decide('APPROVED')">
        <label for="approval-comment"
          >本次审批意见（驳回必填，最多1000字）</label
        >
        <textarea
          id="approval-comment"
          v-model="comment"
          maxlength="1000"
          rows="4"
          :disabled="busy"
        />
        <el-button type="primary" native-type="submit" :loading="busy"
          >通过</el-button
        >
        <el-button type="danger" :disabled="busy" @click="decide('REJECTED')"
          >驳回</el-button
        >
      </form>
      <p v-else-if="!own" role="status">
        当前任务不可提交审批；已处理、等待资源确认或已失效的任务不能重复操作。
      </p>
      <el-button
        v-if="withdrawable"
        type="danger"
        :loading="busy"
        @click="withdraw"
        >撤回申请</el-button
      >
      <p v-else-if="own" class="muted">
        仅第一级尚未通过、未超时且使用时段尚未开始的申请可以撤回。
      </p>
    </div>
  </section>
</template>
<style scoped>
.el-tag {
  height: auto;
  min-height: 24px;
  max-width: 100%;
  white-space: normal;
  line-height: 1.5;
  padding: 3px 9px;
  border-radius: 12px;
}
.detail-actions {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 12px;
  margin: 16px 0;
}
.approval-detail {
  background: white;
  padding: 24px;
  margin-top: 16px;
  border-radius: 8px;
  overflow-wrap: anywhere;
}
dl {
  display: grid;
  grid-template-columns: minmax(80px, 120px) minmax(0, 1fr);
  gap: 12px;
}
dd {
  margin: 0;
  white-space: pre-wrap;
}
li {
  margin-bottom: 12px;
}
textarea {
  display: block;
  box-sizing: border-box;
  width: 100%;
  margin: 12px 0;
  font: inherit;
}
@media (max-width: 480px) {
  .approval-detail {
    padding: 16px;
  }
  dl {
    grid-template-columns: 1fr;
  }
}
</style>
