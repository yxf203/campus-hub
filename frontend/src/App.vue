<template>
  <RouterView v-slot="{ Component }">
    <component :is="Component" v-if="Component" />
    <main v-else class="status-page" role="status">正在连接工作区…</main>
  </RouterView>
</template>
