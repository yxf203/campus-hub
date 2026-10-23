<script setup lang="ts">
import { ref } from "vue";
import type { RoleInput } from "../types";

const props = defineProps<{ permissions: string[]; saving: boolean }>();
const emit = defineEmits<{ save: [input: RoleInput] }>();
const code = ref("");
const name = ref("");
const selectedPermissions = ref<string[]>([]);
const validation = ref("");

function submit() {
  validation.value = "";
  if (!/^[A-Z][A-Z0-9_]{1,31}$/.test(code.value)) {
    validation.value = "角色编码需为大写字母、数字或下划线，长度 2–32。";
    return;
  }
  if (!name.value.trim()) {
    validation.value = "请填写角色名称。";
    return;
  }
  emit("save", {
    code: code.value,
    name: name.value.trim(),
    permissions: [...selectedPermissions.value],
  });
}
</script>

<template>
  <form class="m1-form" @submit.prevent="submit">
    <div class="m1-form-heading">
      <h2>新建角色</h2>
      <p class="muted">只能组合 M1 已定义的权限，不能创建新权限。</p>
    </div>
    <label class="m1-field">
      <span>角色编码</span>
      <input
        v-model="code"
        required
        maxlength="32"
        autocomplete="off"
        :disabled="saving"
      />
    </label>
    <label class="m1-field">
      <span>角色名称</span>
      <input v-model="name" required maxlength="80" :disabled="saving" />
    </label>
    <fieldset class="m1-fieldset">
      <legend>固定权限</legend>
      <label
        v-for="permission in props.permissions"
        :key="permission"
        class="m1-check"
      >
        <input
          v-model="selectedPermissions"
          type="checkbox"
          :value="permission"
          :disabled="saving"
        />
        <span>{{ permission }}</span>
      </label>
    </fieldset>
    <p v-if="validation" class="form-error" role="alert">{{ validation }}</p>
    <button type="submit" class="m1-primary-button" :disabled="saving">
      {{ saving ? "正在保存…" : "创建角色" }}
    </button>
  </form>
</template>
