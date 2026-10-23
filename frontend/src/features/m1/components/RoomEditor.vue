<script setup lang="ts">
import { ref, watch } from "vue";
import type { OpeningWindow, Room, RoomInput } from "../types";

const props = defineProps<{ room: Room | null; saving: boolean }>();
const emit = defineEmits<{ save: [input: RoomInput] }>();
const roomCode = ref("");
const name = ref("");
const allowedDepartmentCode = ref("");
const active = ref(true);
const openingWindows = ref<OpeningWindow[]>([]);
const validation = ref("");
const weekdays = [
  "星期一",
  "星期二",
  "星期三",
  "星期四",
  "星期五",
  "星期六",
  "星期日",
];

function emptyWindow(): OpeningWindow {
  return { dayOfWeek: 1, opensAt: "09:00", closesAt: "18:00" };
}

watch(
  () => props.room,
  (room) => {
    validation.value = "";
    roomCode.value = room?.roomCode ?? "";
    name.value = room?.name ?? "";
    allowedDepartmentCode.value = room?.allowedDepartmentCode ?? "";
    active.value = room?.active ?? true;
    openingWindows.value = room?.openingWindows.map((window) => ({
      ...window,
    })) ?? [emptyWindow()];
  },
  { immediate: true },
);

function addWindow() {
  openingWindows.value.push(emptyWindow());
}

function submit() {
  validation.value = "";
  if (!roomCode.value.trim() || !name.value.trim()) {
    validation.value = "请填写房间编码和名称。";
    return;
  }
  if (
    openingWindows.value.some((window) => window.closesAt <= window.opensAt)
  ) {
    validation.value = "开放时段必须在同一天内，结束时间晚于开始时间。";
    return;
  }
  emit("save", {
    roomCode: roomCode.value.trim(),
    name: name.value.trim(),
    active: active.value,
    allowedDepartmentCode: allowedDepartmentCode.value.trim() || null,
    openingWindows: openingWindows.value.map((window) => ({ ...window })),
  });
}
</script>

<template>
  <form class="m1-form" @submit.prevent="submit">
    <div class="m1-form-heading">
      <h2>{{ room ? "编辑房间" : "新建房间" }}</h2>
      <p class="muted">房间编码创建后不可更改。</p>
    </div>
    <label class="m1-field">
      <span>房间编码</span>
      <input
        v-model="roomCode"
        required
        maxlength="64"
        :disabled="saving || !!room"
        autocomplete="off"
      />
    </label>
    <label class="m1-field">
      <span>房间名称</span>
      <input v-model="name" required maxlength="120" :disabled="saving" />
    </label>
    <label class="m1-field">
      <span>允许预约的院系编码（留空表示不限）</span>
      <input
        v-model="allowedDepartmentCode"
        maxlength="32"
        :disabled="saving"
      />
    </label>
    <label class="m1-check">
      <input v-model="active" type="checkbox" :disabled="saving" />
      <span>房间启用</span>
    </label>
    <fieldset class="m1-fieldset">
      <legend>每周开放时段</legend>
      <div
        v-for="(window, index) in openingWindows"
        :key="index"
        class="m1-window-row"
      >
        <label class="m1-field">
          <span>星期</span>
          <select v-model.number="window.dayOfWeek" :disabled="saving">
            <option
              v-for="(day, dayIndex) in weekdays"
              :key="day"
              :value="dayIndex + 1"
            >
              {{ day }}
            </option>
          </select>
        </label>
        <label class="m1-field">
          <span>开始</span>
          <input
            v-model="window.opensAt"
            type="time"
            required
            :disabled="saving"
          />
        </label>
        <label class="m1-field">
          <span>结束</span>
          <input
            v-model="window.closesAt"
            type="time"
            required
            :disabled="saving"
          />
        </label>
        <button
          type="button"
          class="m1-text-button"
          :disabled="saving"
          @click="openingWindows.splice(index, 1)"
        >
          移除
        </button>
      </div>
      <button
        type="button"
        class="m1-secondary-button"
        :disabled="saving"
        @click="addWindow"
      >
        添加开放时段
      </button>
    </fieldset>
    <p v-if="validation" class="form-error" role="alert">{{ validation }}</p>
    <button type="submit" class="m1-primary-button" :disabled="saving">
      {{ saving ? "正在保存…" : "保存房间" }}
    </button>
  </form>
</template>
