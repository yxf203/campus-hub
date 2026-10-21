<script setup lang="ts">
defineProps<{ code: string; title: string; message: string }>();
</script>
<template>
  <main class="status-page">
    <p class="status-code">{{ code }}</p>
    <h1>{{ title }}</h1>
    <p class="muted">{{ message }}</p>
    <RouterLink to="/app">返回工作区 →</RouterLink>
  </main>
</template>
