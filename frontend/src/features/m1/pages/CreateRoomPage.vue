<script setup lang="ts">
import { onMounted, ref } from "vue";
import WorkspacePageHeading from "../../../shared/components/WorkspacePageHeading.vue";
import { errorMessage } from "../../../shared/api/client";
import { createRoom, listBuildings } from "../api/admin";
import RoomEditor from "../components/RoomEditor.vue";
import type { Building, RoomInput } from "../types";

const buildings = ref<Building[]>([]);
const loadingError = ref("");
const error = ref("");
const success = ref("");
const saving = ref(false);
const formKey = ref(0);

async function loadBuildings() {
  loadingError.value = "";
  try {
    buildings.value = await listBuildings();
  } catch (cause) {
    loadingError.value = errorMessage(cause, "楼宇列表暂时无法加载。");
  }
}

onMounted(loadBuildings);

async function save(input: RoomInput) {
  if (saving.value) return;
  saving.value = true;
  error.value = success.value = "";
  try {
    const room = await createRoom(input);
    success.value = `已新建 ${room.roomCode}，共 ${input.seatCount} 个座位。`;
    formKey.value++;
  } catch (cause) {
    error.value = errorMessage(cause, "新建房间失败，请检查后重试。");
  } finally {
    saving.value = false;
  }
}
</script>

<template>
  <section>
    <WorkspacePageHeading>房间登记</WorkspacePageHeading>
    <p v-if="loadingError" class="form-error" role="alert">
      {{ loadingError }}
      <button type="button" class="m1-text-button" @click="loadBuildings">
        重试
      </button>
    </p>
    <p v-else-if="!buildings.length" role="status">暂未获取到可用楼宇。</p>
    <div v-else class="m1-card">
      <p v-if="error" class="form-error" role="alert">{{ error }}</p>
      <p v-if="success" class="m1-success" role="status">{{ success }}</p>
      <RoomEditor
        :key="formKey"
        :room="null"
        :buildings="buildings"
        :saving="saving"
        @save="save"
      />
    </div>
  </section>
</template>
