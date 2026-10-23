<script setup lang="ts">
import { ref, watch } from "vue";
import type { OutletType, Seat, SeatInput } from "../types";

const props = defineProps<{
  roomCode: string;
  seat: Seat | null;
  saving: boolean;
}>();
const emit = defineEmits<{ save: [input: SeatInput] }>();
const seatCode = ref("");
const active = ref(true);
const outletType = ref<OutletType>("NONE");
const validation = ref("");

watch(
  () => [props.roomCode, props.seat] as const,
  ([, seat]) => {
    validation.value = "";
    seatCode.value = seat?.seatCode ?? "";
    active.value = seat?.active ?? true;
    outletType.value = seat?.outletType ?? "NONE";
  },
  { immediate: true },
);

function submit() {
  validation.value = "";
  if (!seatCode.value.trim()) {
    validation.value = "请填写座位编码。";
    return;
  }
  emit("save", {
    seatCode: seatCode.value.trim(),
    roomCode: props.roomCode,
    active: active.value,
    outletType: outletType.value,
  });
}
</script>

<template>
  <form class="m1-form" @submit.prevent="submit">
    <div class="m1-form-heading">
      <h3>{{ seat ? "编辑座位" : "添加座位" }}</h3>
      <p class="muted">所属房间：{{ roomCode }}</p>
    </div>
    <label class="m1-field">
      <span>座位编码</span>
      <input
        v-model="seatCode"
        required
        maxlength="64"
        :disabled="saving || !!seat"
        autocomplete="off"
      />
    </label>
    <label class="m1-field">
      <span>插座类型</span>
      <select v-model="outletType" :disabled="saving">
        <option value="NONE">无插座</option>
        <option value="FIXED">固定插座</option>
        <option value="MOVABLE_RAIL">移动插座轨道</option>
      </select>
    </label>
    <label class="m1-check">
      <input v-model="active" type="checkbox" :disabled="saving" />
      <span>座位启用</span>
    </label>
    <p v-if="validation" class="form-error" role="alert">{{ validation }}</p>
    <button type="submit" class="m1-primary-button" :disabled="saving">
      {{ saving ? "正在保存…" : "保存座位" }}
    </button>
  </form>
</template>
