<script setup lang="ts">
import WorkspacePageHeading from "./WorkspacePageHeading.vue";
defineProps<{ code: string; title: string; message: string }>();
</script>
<template>
  <main class="status-page">
    <p class="status-code">{{ code }}</p>
    <WorkspacePageHeading>{{ title }}</WorkspacePageHeading>
    <p class="muted">{{ message }}</p>
  </main>
</template>
