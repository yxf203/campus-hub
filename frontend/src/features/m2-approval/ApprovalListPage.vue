<script setup lang="ts">
import WorkspacePageHeading from "../../shared/components/WorkspacePageHeading.vue";
import { computed, ref, watch } from "vue";
import { useRoute } from "vue-router";
import {
  ElMessageBox,
  ElMessage,
  ElTag,
  ElInput,
  ElSelect,
  ElOption,
} from "element-plus";
import "element-plus/es/components/select/style/css";
import "element-plus/es/components/input/style/css";
import "element-plus/es/components/message-box/style/css";
import "element-plus/es/components/message/style/css";
import "element-plus/es/components/tag/style/css";
import {
  getTasks,
  getOwn,
  withdrawApplication,
  label,
  roomLabel,
  progress,
  statusTone,
  time,
  approvalPageSize,
  type ApprovalPage,
  type OwnFilters,
} from "./api";
import { errorMessage } from "../../shared/api/client";
const route = useRoute();
const own = computed(() => route.path.includes("/applications"));
const status = ref("PENDING"),
  page = ref(1),
  busy = ref(false),
  error = ref("");
const data = ref<ApprovalPage>({ items: [], total: 0 });
const ownStatus = ref("ALL"),
  roomKeyword = ref(""),
  submittedFrom = ref(""),
  submittedTo = ref("");
const applied = ref<OwnFilters>({ status: "ALL" });
const dateError = ref("");
const withdrawing = ref<string | null>(null);
const ownOptions = {
  ALL: "全部状态",
  PENDING_REVIEW: "待审批",
  CONFIRMING: "等待资源确认",
  APPROVED: "已通过",
  REJECTED: "已驳回",
  WITHDRAWN: "已撤回",
  CANCELLING: "正在释放占用",
  EXPIRED: "已超时",
  RESOURCE_CONFLICT: "资源冲突",
};
const taskOptions = {
  PENDING: "待处理",
  PROCESSED: "已处理",
  INVALID: "已失效",
};
const filter = computed({
  get: () => (own.value ? ownStatus.value : status.value),
  set: (value: string) => {
    if (own.value) ownStatus.value = value;
    else status.value = value;
  },
});
const withdrawalKeys = new Map<string, string>();
const totalPages = computed(() =>
  Math.max(1, Math.ceil(data.value.total / approvalPageSize)),
);
let generation = 0;
function search() {
  if (
    submittedFrom.value &&
    submittedTo.value &&
    submittedFrom.value > submittedTo.value
  ) {
    dateError.value = "提交开始日期不能晚于结束日期。";
    return;
  }
  dateError.value = "";
  page.value = 1;
  applied.value = {
    status: ownStatus.value,
    roomKeyword: roomKeyword.value.trim() || undefined,
    submittedFrom: submittedFrom.value || undefined,
    submittedTo: submittedTo.value || undefined,
  };
}
function clearFilters() {
  ownStatus.value = "ALL";
  roomKeyword.value = "";
  submittedFrom.value = "";
  submittedTo.value = "";
  search();
}
async function load() {
  const request = ++generation;
  busy.value = true;
  error.value = "";
  try {
    const response = own.value
      ? await getOwn(page.value, applied.value)
      : await getTasks(status.value, page.value);
    if (request === generation) {
      const lastPage = Math.max(
        1,
        Math.ceil(response.total / approvalPageSize),
      );
      if (page.value > lastPage) {
        page.value = lastPage;
        return;
      }
      data.value = response;
    }
  } catch (e) {
    if (request === generation) {
      error.value = errorMessage(e);
      data.value = { items: [], total: 0 };
    }
  } finally {
    if (request === generation) busy.value = false;
  }
}
watch([submittedFrom, submittedTo], () => {
  dateError.value = "";
});
watch([status, own], () => {
  page.value = 1;
});
watch([page, status, own, applied], load, {
  immediate: true,
});
async function withdraw(id: string) {
  try {
    await ElMessageBox.confirm(
      "仅第一级尚未通过时可以撤回。确认撤回此申请？撤回后审批流程将终止。",
      "确认撤回",
      { confirmButtonText: "确认撤回", cancelButtonText: "取消" },
    );
  } catch {
    return;
  }
  withdrawing.value = id;
  const key = withdrawalKeys.get(id) ?? crypto.randomUUID();
  withdrawalKeys.set(id, key);
  try {
    const result = await withdrawApplication(id, key);
    window.dispatchEvent(new Event("notifications-changed"));
    ElMessage.success(
      result.application.approval_status === "WITHDRAWN"
        ? "申请已撤回"
        : "撤回已提交，正在等待资源释放确认",
    );
    await load();
  } catch (e) {
    const message = errorMessage(e);
    await load();
    error.value = message;
  } finally {
    withdrawing.value = null;
  }
}
</script>
<template>
  <section>
    <WorkspacePageHeading>{{
      own ? "我的申请" : "审批待办"
    }}</WorkspacePageHeading>
    <p v-if="!own" role="status">待处理：{{ data.pendingCount ?? 0 }} 项</p>
    <form
      class="approval-toolbar filters"
      @submit.prevent="own ? search() : load()"
    >
      <div class="filter-field">
        <label for="approval-filter">{{ own ? "申请状态" : "任务状态" }}</label>
        <el-select
          id="approval-filter"
          v-model="filter"
          :aria-label="own ? '申请状态' : '任务状态'"
          popper-class="approval-options"
          size="large"
        >
          <el-option
            v-for="(text, value) in own ? ownOptions : taskOptions"
            :key="value"
            :label="text"
            :value="value"
          >
            <span>{{ text }}</span
            ><span v-if="filter === value" class="check" aria-hidden="true"
              >✓</span
            >
          </el-option>
        </el-select>
      </div>
      <template v-if="own">
        <div class="filter-field room-search">
          <label for="room-keyword">教室编号</label>
          <el-input
            id="room-keyword"
            v-model="roomKeyword"
            size="large"
            placeholder="例如 JA、101 或 JA101"
            maxlength="64"
            clearable
          />
        </div>
        <label class="filter-field" for="submitted-from"
          >提交开始日期<input
            id="submitted-from"
            v-model="submittedFrom"
            type="date"
        /></label>
        <label class="filter-field" for="submitted-to"
          >提交结束日期<input
            id="submitted-to"
            v-model="submittedTo"
            type="date"
        /></label>
        <el-button type="primary" native-type="submit" :loading="busy"
          >搜索</el-button
        >
        <el-button native-type="button" @click="clearFilters"
          >清除筛选</el-button
        >
      </template>
      <el-button v-else :loading="busy" native-type="submit">刷新</el-button>
    </form>
    <p v-if="own && dateError" class="form-error" role="alert">
      {{ dateError }}
    </p>
    <p v-if="!own && status === 'PENDING'" class="muted">
      按教室使用时间由近到远排列。同一时间优先显示先提交的申请。
    </p>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="busy" role="status">正在加载…</p>
    <p v-else-if="!error && !data.items.length">
      {{ own ? "没有符合条件的申请" : "暂无符合条件的任务" }}
    </p>
    <div v-if="!error" class="approval-items">
      <article
        v-for="item in data.items"
        :key="item.task_id ?? item.application_id"
        class="approval-card"
      >
        <h2>{{ item.activity_name }}</h2>
        <p>{{ item.applicant_name_snapshot }} · {{ roomLabel(item) }}</p>
        <p>{{ time(item.starts_at) }} — {{ time(item.ends_at) }}</p>
        <p>用途：{{ item.purpose }}</p>
        <p>提交时间：{{ time(item.submitted_at) }}</p>
        <p>
          <el-tag :type="statusTone(item.approval_status)">{{
            progress(
              item.approval_status,
              item.current_level,
              item.termination_kind,
            )
          }}</el-tag>
          <span v-if="!own">
            · 本任务：<el-tag :type="statusTone(item.task_status)">{{
              label(item.task_status)
            }}</el-tag></span
          >
        </p>
        <p v-if="!own">审批截止：{{ time(item.task_deadline) }}</p>
        <div class="approval-actions">
          <RouterLink
            :to="
              own
                ? `/app/m2/approval/applications/${item.application_id}`
                : `/app/m2/approval/tasks/${item.task_id}`
            "
            >{{ own ? "查看详情" : "查看申请与审批" }} →</RouterLink
          >
          <el-button
            v-if="own && item.can_withdraw"
            type="danger"
            :loading="withdrawing === item.application_id"
            :disabled="withdrawing !== null || busy"
            @click="withdraw(item.application_id)"
            >撤回申请</el-button
          >
        </div>
      </article>
    </div>
    <div class="approval-toolbar">
      <el-button :disabled="page === 1 || busy" @click="page--"
        >上一页</el-button
      ><span
        >第 {{ page }} / {{ totalPages }} 页，共 {{ data.total }} 项（每页
        {{ approvalPageSize }} 项）</span
      ><el-button :disabled="page >= totalPages || busy" @click="page++"
        >下一页</el-button
      >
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
.approval-toolbar {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  align-items: center;
  margin: 16px 0;
}
.approval-actions {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 12px;
  margin-top: 16px;
}
.approval-items {
  display: grid;
  gap: 16px;
}
.approval-card {
  padding: 20px;
  border: 1px solid #dce3ec;
  border-radius: 8px;
  background: white;
  overflow-wrap: anywhere;
}
.filters {
  align-items: flex-end;
  padding: 16px;
  background: white;
  border: 1px solid #dce3ec;
  border-radius: 10px;
}
.filter-field {
  display: grid;
  gap: 6px;
  font-size: 14px;
  color: #35475e;
  flex: 1 1 165px;
  min-width: 0;
  max-width: 240px;
}
.room-search {
  flex-basis: 225px;
}
.filters .el-button {
  height: 40px;
  margin: 0;
}
.filters :deep(.el-select__wrapper),
.filters :deep(.el-input__wrapper),
.filters .el-button {
  border-radius: 8px;
}
.check {
  float: right;
  margin-left: 12px;
}
input[type="date"] {
  font: inherit;
  color: inherit;
  border-radius: 8px;
  border: 1px solid var(--el-border-color, #dce3ec);
  padding: 0 12px;
  width: 100%;
  min-width: 0;
  height: 40px;
  box-sizing: border-box;
}
@media (max-width: 600px) {
  .filter-field {
    flex-basis: 100%;
    max-width: none;
  }
}
</style>
