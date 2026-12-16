<script setup lang="ts">
import WorkspacePageHeading from "../../shared/components/WorkspacePageHeading.vue";
import { computed, ref, watch } from "vue";
import { useRouter } from "vue-router";
import { ElTag } from "element-plus";
import "element-plus/es/components/tag/style/css";
import { errorMessage } from "../../shared/api/client";
import { listNotices, readNotice, type Notice } from "./api";
import { useNotifications } from "./store";
const notices = useNotifications(),
  router = useRouter();
const items = ref<Notice[]>([]),
  total = ref(0),
  page = ref(1),
  unreadOnly = ref(false),
  busy = ref(false),
  error = ref("");
const pages = computed(() => Math.max(1, Math.ceil(total.value / 20)));
let generation = 0;
async function load() {
  const request = ++generation;
  busy.value = true;
  error.value = "";
  try {
    const data = await listNotices(page.value, unreadOnly.value);
    if (request !== generation) return;
    total.value = data.total;
    if (page.value > pages.value) {
      page.value = pages.value;
      return;
    }
    items.value = data.items;
  } catch (e) {
    if (request === generation) error.value = errorMessage(e);
  } finally {
    if (request === generation) busy.value = false;
  }
}
watch(page, load, { immediate: true });
watch(unreadOnly, () => {
  if (page.value !== 1) page.value = 1;
  else void load();
});
async function mark(notice: Notice, open = false) {
  if (busy.value) return;
  busy.value = true;
  error.value = "";
  try {
    await readNotice(notice.id);
    await notices.refresh();
    if (open) await router.push(notice.target_path);
    else await load();
  } catch (e) {
    error.value = errorMessage(e);
  } finally {
    busy.value = false;
  }
}
function time(value: string) {
  return new Date(value).toLocaleString("zh-CN", { timeZone: "Asia/Shanghai" });
}
async function refresh() {
  await Promise.all([load(), notices.refresh()]);
}
</script>
<template>
  <section>
    <WorkspacePageHeading>我的通知</WorkspacePageHeading>
    <p role="status">
      未读通知：{{ notices.unreadCount }} 条 · 待审批：{{
        notices.pendingCount
      }}
      项 · 报修待办：{{ notices.m3TodoCount }} 项
    </p>
    <p v-if="notices.error" role="status" class="form-error">
      {{ notices.error }}
    </p>
    <div class="notice-toolbar">
      <label><input v-model="unreadOnly" type="checkbox" />仅看未读</label>
      <el-button :loading="busy" @click="refresh">刷新通知</el-button>
      <RouterLink v-if="notices.pendingCount > 0" to="/app/m2/approval/tasks"
        >处理待办 →</RouterLink
      >
    </div>
    <p v-if="error" role="alert" class="form-error">{{ error }}</p>
    <p v-if="!busy && !error && !items.length">暂无符合条件的通知。</p>
    <div class="notice-list" :aria-busy="busy">
      <article v-for="notice in items" :key="notice.id" class="notice-card">
        <h2>
          {{ notice.title }}
          <el-tag :type="notice.read_at ? 'info' : 'warning'">{{
            notice.read_at ? "已读" : "未读"
          }}</el-tag>
        </h2>
        <p class="notice-content">{{ notice.content }}</p>
        <p class="muted">{{ time(notice.occurred_at) }}</p>
        <div class="notice-toolbar">
          <el-button
            type="primary"
            link
            :disabled="busy"
            @click="mark(notice, true)"
            >查看详情 →</el-button
          >
          <el-button
            v-if="!notice.read_at"
            :disabled="busy"
            @click="mark(notice)"
            >标记已读</el-button
          >
        </div>
      </article>
    </div>
    <div class="notice-toolbar">
      <el-button :disabled="page === 1 || busy" @click="page--"
        >上一页</el-button
      >
      <span>第 {{ page }} / {{ pages }} 页，共 {{ total }} 条</span>
      <el-button :disabled="page >= pages || busy" @click="page++"
        >下一页</el-button
      >
    </div>
  </section>
</template>
<style scoped>
.notice-toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin: 16px 0;
}
.notice-list {
  display: grid;
  gap: 16px;
}
.notice-card {
  padding: 20px;
  background: white;
  border: 1px solid #dce3ec;
  border-radius: 8px;
  overflow-wrap: anywhere;
}
.notice-card h2 {
  font-size: 18px;
  margin-top: 0;
}
.notice-content {
  white-space: pre-wrap;
  line-height: 1.7;
}
</style>
