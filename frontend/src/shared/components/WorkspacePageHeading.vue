<script setup lang="ts">
defineProps<{ titleId?: string; flush?: boolean }>();
</script>

<template>
  <div class="workspace-page-heading" :class="{ flush }">
    <h1 :id="titleId"><slot /></h1>
    <RouterLink to="/app">返回校园资源功能</RouterLink>
  </div>
</template>

<style scoped>
.workspace-page-heading:not(.flush) {
  margin-bottom: var(--space-4);
}
.workspace-page-heading h1 {
  margin: 0 0 var(--space-4);
  font-size: 28px;
  font-weight: 650;
}
</style>
