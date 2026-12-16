<script setup lang="ts">
defineProps<{
  selected: boolean;
  tone: "green" | "yellow" | "orange" | "red" | "grey";
  label: string;
}>();
</script>

<template>
  <button
    type="button"
    class="hour-button"
    :class="tone"
    :aria-pressed="selected"
  >
    <strong>
      <svg
        v-if="selected"
        aria-hidden="true"
        viewBox="0 0 16 16"
        width="14"
        height="14"
        fill="none"
      >
        <path
          d="m3 8 3.2 3.3L13 4.7"
          stroke="currentColor"
          stroke-width="2.2"
          stroke-linecap="round"
          stroke-linejoin="round"
        />
      </svg>
      {{ label }}
    </strong>
    <small><slot /></small>
  </button>
</template>

<style scoped>
.hour-button {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: var(--space-1);
  min-height: 64px;
  padding: var(--space-2) 3px;
  border-radius: var(--radius);
  border: 1px solid color-mix(in srgb, currentColor 18%, transparent);
  font-variant-numeric: tabular-nums;
  cursor: pointer;
}
.hour-button strong {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  white-space: nowrap;
  line-height: 1.4;
}
.hour-button small {
  text-wrap: balance;
  font-size: 12px;
  line-height: 1.4;
}
.hour-button.green {
  background: #e1f6eb;
  color: #176344;
}
.hour-button.yellow {
  background: #fff3cc;
  color: #795200;
}
.hour-button.orange {
  background: #ffe5cc;
  color: #8c3d0c;
}
.hour-button.red {
  background: #fee6e5;
  color: #9b3535;
}
.hour-button.grey {
  background: #f1f5f9;
  color: #526277;
}
.hour-button[aria-pressed="true"] {
  color: white;
  background: var(--color-primary);
  border-color: var(--color-primary);
  box-shadow: 0 2px 4px rgb(37 99 235 / 16%);
}
.hour-button:disabled {
  cursor: not-allowed;
}
@media (hover: hover) {
  .hour-button:enabled:hover {
    border-color: var(--color-primary);
    filter: brightness(0.96);
  }
}
.hour-button:focus-visible {
  outline: 2px solid #1e3a8a;
  outline-offset: 1px;
}
</style>
