<script setup lang="ts">
import { computed, ref, watch } from "vue";
import { useRoute } from "vue-router";
import { ElMessageBox, ElMessage, ElTag } from "element-plus";
import "element-plus/es/components/message-box/style/css";
import "element-plus/es/components/message/style/css";
import "element-plus/es/components/tag/style/css";
import {
  getTasks,
  getOwn,
  withdrawApplication,
  label,
  progress,
  statusTone,
  time,
  approvalPageSize,
  type ApprovalPage,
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
  submittedFrom = ref(""),
  submittedTo = ref("");
const withdrawing = ref<string | null>(null);
const withdrawalKeys = new Map<string, string>();
const totalPages = computed(() =>
  Math.max(1, Math.ceil(data.value.total / approvalPageSize)),
);
let generation = 0;
async function load() {
  const request = ++generation;
  busy.value = true;
  error.value = "";
  if (
    own.value &&
    submittedFrom.value &&
    submittedTo.value &&
    submittedFrom.value > submittedTo.value
  ) {
    error.value = "提交开始日期不能晚于结束日期。";
    busy.value = false;
    return;
  }
  try {
    const response = own.value
      ? await getOwn(page.value, {
          status: ownStatus.value,
          submittedFrom: submittedFrom.value || undefined,
          submittedTo: submittedTo.value || undefined,
        })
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
watch(status, () => {
  page.value = 1;
});
watch([page, status, own], load, { immediate: true });
watch([ownStatus, submittedFrom, submittedTo], () => {
  if (page.value !== 1) page.value = 1;
  else load();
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
    <h1>{{ own ? "我的申请" : "审批待办" }}</h1>
    <p><RouterLink to="/app">返回校园资源功能</RouterLink></p>
    <p v-if="!own" role="status">待处理：{{ data.pendingCount ?? 0 }} 项</p>
    <div class="approval-toolbar">
      <template v-if="own">
        <div>
          <label for="own-status">申请状态</label>
          <select id="own-status" v-model="ownStatus">
            <option value="ALL">全部状态</option>
            <option value="PENDING_REVIEW">待审批</option>
            <option value="CONFIRMING">等待资源确认</option>
            <option value="APPROVED">已通过</option>
            <option value="REJECTED">已驳回</option>
            <option value="WITHDRAWN">已撤回</option>
            <option value="CANCELLING">正在释放占用</option>
            <option value="EXPIRED">已超时</option>
            <option value="RESOURCE_CONFLICT">资源冲突</option>
          </select>
        </div>
        <label for="submitted-from"
          >提交开始日期<input
            id="submitted-from"
            v-model="submittedFrom"
            type="date"
        /></label>
        <label for="submitted-to"
          >提交结束日期<input
            id="submitted-to"
            v-model="submittedTo"
            type="date"
        /></label>
        <el-button
          @click="
            ownStatus = 'ALL';
            submittedFrom = '';
            submittedTo = '';
          "
          >清除筛选</el-button
        >
      </template>
      <div v-if="!own">
        <label for="approval-filter">任务状态</label>
        <select id="approval-filter" v-model="status">
          <option value="PENDING">待处理</option>
          <option value="PROCESSED">已处理</option>
          <option value="INVALID">已失效</option>
        </select>
      </div>
      <el-button :loading="busy" @click="load">刷新</el-button>
    </div>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="busy" role="status">正在加载…</p>
    <p v-else-if="!error && !data.items.length">暂无符合条件的申请。</p>
    <div v-if="!error" class="approval-items">
      <article
        v-for="item in data.items"
        :key="item.task_id ?? item.application_id"
        class="approval-card"
      >
        <h2>{{ item.activity_name }}</h2>
        <p>
          {{ item.applicant_name_snapshot }} · {{ item.room_name_snapshot }}（{{
            item.room_code
          }}）
        </p>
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
select {
  margin-left: 8px;
  padding: 8px;
}
input[type="date"] {
  padding: 8px;
  margin-left: 8px;
  max-width: 100%;
  box-sizing: border-box;
}
</style>
