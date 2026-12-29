<script setup lang="ts">
import WorkspacePageHeading from "../../../shared/components/WorkspacePageHeading.vue";
import { computed, onMounted, ref } from "vue";
import { errorMessage } from "../../../shared/api/client";
import {
  createRole,
  getRoleCatalog,
  listRoleAssignments,
  saveRoleAssignment,
} from "../api/admin";
import RoleEditor from "../components/RoleEditor.vue";
import { useM1Access } from "../store";
import type {
  RoleAssignment,
  RoleAssignmentInput,
  RoleCatalog,
  RoleInput,
} from "../types";

const m1 = useM1Access();
const catalog = ref<RoleCatalog>({ permissions: [], roles: [] });
const assignments = ref<RoleAssignment[]>([]);
const username = ref("");
const selectedRoles = ref<string[]>([]);
const roomScopes = ref("");
const loading = ref(false);
const saving = ref(false);
const error = ref("");
const success = ref("");
const isGlobalAdmin = computed(
  () => m1.user?.roles.includes("M1_ADMIN") ?? false,
);
const assignableRoles = computed(() =>
  catalog.value.roles.filter(
    (role) =>
      isGlobalAdmin.value ||
      (role.code !== "M1_ADMIN" &&
        !role.permissions.includes("m1:rooms:create")),
  ),
);

async function load() {
  loading.value = true;
  error.value = "";
  try {
    [catalog.value, assignments.value] = await Promise.all([
      getRoleCatalog(),
      listRoleAssignments(),
    ]);
  } catch (cause) {
    error.value = errorMessage(cause, "角色数据暂时无法加载。");
  } finally {
    loading.value = false;
  }
}

onMounted(load);

async function create(input: RoleInput) {
  saving.value = true;
  error.value = "";
  success.value = "";
  try {
    await createRole(input);
    success.value = "角色已创建。";
    await load();
  } catch (cause) {
    error.value = errorMessage(cause, "角色创建失败，请检查编码和权限。");
  } finally {
    saving.value = false;
  }
}

async function assign() {
  saving.value = true;
  error.value = "";
  success.value = "";
  const input: RoleAssignmentInput = {
    username: username.value.trim(),
    roleCodes: [...selectedRoles.value],
    roomScopes: roomScopes.value
      .split(",")
      .map((value) => value.trim())
      .filter(Boolean),
  };
  try {
    await saveRoleAssignment(input);
    success.value = `已保存 ${input.username} 的 M1 角色与房间范围。`;
    await load();
  } catch (cause) {
    error.value = errorMessage(
      cause,
      "分配失败，请检查用户名、角色和房间编码。",
    );
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <section :aria-busy="loading">
    <p class="eyebrow">M1 · ACCESS CONTROL</p>
    <WorkspacePageHeading>M1 角色与范围</WorkspacePageHeading>
    <p class="muted">
      角色只能组合固定权限；房间范围按用户保存，不会连带扩大同角色其他人的权限。
    </p>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="success" class="m1-success" role="status">{{ success }}</p>
    <p v-if="loading" class="muted" role="status">正在加载角色数据…</p>

    <div class="m1-admin-grid">
      <section class="m1-card">
        <RoleEditor
          :permissions="catalog.permissions"
          :saving="saving"
          @save="create"
        />
      </section>
      <section class="m1-card">
        <h2>已有角色</h2>
        <ul class="m1-record-list">
          <li
            v-for="role in catalog.roles"
            :key="role.code"
            class="m1-role-row"
          >
            <strong
              >{{ role.name }} <small>{{ role.code }}</small></strong
            >
            <span class="muted">{{
              role.permissions.length
                ? role.permissions.join(" · ")
                : "暂无权限"
            }}</span>
          </li>
        </ul>
      </section>
    </div>

    <section class="m1-card m1-seat-panel">
      <h2>分配用户角色与房间范围</h2>
      <form class="m1-form" @submit.prevent="assign">
        <label class="m1-field">
          <span>平台用户名</span>
          <input
            v-model="username"
            required
            maxlength="64"
            autocomplete="off"
            :disabled="saving"
          />
        </label>
        <fieldset class="m1-fieldset">
          <legend>角色</legend>
          <label
            v-for="role in assignableRoles"
            :key="role.code"
            class="m1-check"
          >
            <input
              v-model="selectedRoles"
              type="checkbox"
              :value="role.code"
              :disabled="saving"
            />
            <span>{{ role.name }}（{{ role.code }}）</span>
          </label>
        </fieldset>
        <label class="m1-field">
          <span>房间范围编码（逗号分隔；留空表示没有房间范围）</span>
          <input
            v-model="roomScopes"
            :disabled="saving"
            placeholder="LIB-A, LIB-B"
          />
        </label>
        <p class="muted">
          用户名只用于 M1 本地授权；平台用户 ID
          和姓名由本人登录后从身份服务同步。
        </p>
        <button type="submit" class="m1-primary-button" :disabled="saving">
          {{ saving ? "正在保存…" : "保存分配" }}
        </button>
      </form>
    </section>

    <section class="m1-card m1-seat-panel">
      <h2>当前分配</h2>
      <p v-if="!assignments.length && !loading" class="muted">
        目前还没有 M1 角色分配。
      </p>
      <ul class="m1-record-list">
        <li
          v-for="assignment in assignments"
          :key="assignment.username"
          class="m1-role-row"
        >
          <strong>{{ assignment.username }}</strong>
          <span>角色：{{ assignment.roleCodes.join("、") || "无" }}</span>
          <span class="muted"
            >房间范围：{{ assignment.roomScopes.join("、") || "无" }}</span
          >
        </li>
      </ul>
    </section>
  </section>
</template>
