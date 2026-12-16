<template>
  <p class="hour-hint">
    <span>已选</span>
    再点一次可取消。连续选择时，点首尾缩短一小时，点中间清空整段。
  </p>
</template>

<style scoped>
.hour-hint {
  color: var(--color-muted);
  font-size: 13px;
  line-height: 1.6;
}
.hour-hint span {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  margin-right: var(--space-2);
  color: var(--color-text);
  white-space: nowrap;
}
.hour-hint span::before {
  content: "";
  width: 12px;
  height: 12px;
  border-radius: 3px;
  background: var(--color-primary);
}
</style>
