<script setup lang="ts">
import { onMounted, ref } from "vue";
import { errorMessage } from "../../../shared/api/client";
import { useM1Access } from "../store";
import { useM2Access } from "../../m2/store";
import { useIdentity } from "../../identity/store";

const m1 = useM1Access();
const m2 = useM2Access();
const identity = useIdentity();
const error = ref("");

onMounted(async () => {
  try {
    await m1.restore();
  } catch (cause) {
    error.value = errorMessage(cause, "M1 管理功能暂时无法连接。");
  }
});
</script>

<template>
  <section>
    <p class="eyebrow">WORKSPACE</p>
    <h1>工作区</h1>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <section class="empty-workspace">
      <p class="muted">从这里进入你有权限使用的校园资源功能。</p>
      <nav class="workspace-links" aria-label="校园资源功能">
        <RouterLink
          v-if="identity.user?.permissions.includes('m2:approval:read')"
          to="/app/m2/approval/tasks"
          class="workspace-link"
        >
          <span>审批待办</span
          ><span class="muted">处理分配给自己的教室申请 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:availability:read')"
          to="/app/m1/search"
          class="workspace-link"
        >
          <span>自习座位预约</span>
          <span class="muted">查看可用房间和座位并提交预约 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:booking:self:read')"
          to="/app/m1/bookings"
          class="workspace-link"
        >
          <span>我的预约</span>
          <span class="muted">查看当前预约、签到或提前取消 →</span>
        </RouterLink>
        <RouterLink
          v-if="m2.permissions.includes('m2:classroom:read')"
          to="/app/m2/classrooms"
          class="workspace-link"
        >
          <span>整教室申请</span>
          <span class="muted">查询可用教室并提交整教室使用申请 →</span>
        </RouterLink>
        <RouterLink
          v-if="m2.permissions.includes('m2:application:self:read')"
          to="/app/m2/approval/applications"
          class="workspace-link"
        >
          <span>我的申请进度</span
          ><span class="muted">查看教室申请与审批历史 →</span>
        </RouterLink>
        <RouterLink
          v-if="identity.user?.permissions.includes('m3:access')"
          to="/app/m3"
          class="workspace-link"
        >
          <span>物业报修</span>
          <span class="muted"
            >提交设施故障，查看派单、维修进度与验收结果 →</span
          >
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:rooms:create')"
          to="/app/m1/admin/rooms/new"
          class="workspace-link"
        >
          <span>新建房间</span>
          <span class="muted">登记教室、开放时段和初始座位 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:rooms:manage')"
          to="/app/m1/admin/rooms"
          class="workspace-link"
        >
          <span>房间与座位</span>
          <span class="muted">维护房间开放时段和座位信息 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:roles:manage')"
          to="/app/m1/admin/roles"
          class="workspace-link"
        >
          <span>M1 角色与范围</span>
          <span class="muted">组合固定权限并分配管理范围 →</span>
        </RouterLink>
        <RouterLink
          v-if="m1.user?.permissions.includes('m1:statistics:read')"
          to="/app/m1/admin/statistics"
          class="workspace-link"
        >
          <span>预约统计</span>
          <span class="muted">按日期和房间查看座位使用情况 →</span>
        </RouterLink>
        <p
          v-if="
            m1.ready &&
            m2.ready &&
            !m1.user?.permissions.length &&
            !identity.user?.permissions.includes('m2:approval:read') &&
            !m2.permissions.includes('m2:classroom:read') &&
            !identity.user?.permissions.includes('m3:access')
          "
          class="muted"
        >
          目前没有已分配的校园资源功能权限，请联系管理员。
        </p>
      </nav>
    </section>
  </section>
</template>
