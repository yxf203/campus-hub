<script setup lang="ts">
function retry() {
  window.location.replace("/app");
}
</script>
<template>
  <main class="status-page">
    <p class="eyebrow">连接暂时中断</p>
    <h1>暂时无法连接服务</h1>
    <p class="muted">请稍后重试，或联系管理员。</p>
    <el-button type="primary" @click="retry">重新连接</el-button>
  </main>
</template>
