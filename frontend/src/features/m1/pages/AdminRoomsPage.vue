<script setup lang="ts">
import WorkspacePageHeading from "../../../shared/components/WorkspacePageHeading.vue";
import { computed, onMounted, ref, watch } from "vue";
import { errorMessage } from "../../../shared/api/client";
import { useM1Access } from "../store";
import type { Building, Room, RoomInput, Seat, SeatInput } from "../types";
import {
  createRoom,
  createSeat,
  listBuildings,
  listRooms,
  listSeats,
  updateRoom,
  updateSeat,
} from "../api/admin";
import RoomEditor from "../components/RoomEditor.vue";
import SeatEditor from "../components/SeatEditor.vue";

const m1 = useM1Access();
const rooms = ref<Room[]>([]);
const buildings = ref<Building[]>([]);
const buildingError = ref("");
const seats = ref<Seat[]>([]);
const selectedRoom = ref<Room | null>(null);
const selectedSeat = ref<Seat | null>(null);
const loading = ref(false);
const loadingSeats = ref(false);
const savingRoom = ref(false);
const savingSeat = ref(false);
const error = ref("");
const success = ref("");
const canCreateRoom = computed(
  () => m1.user?.roles.includes("M1_ADMIN") ?? false,
);
const canManageSeats = computed(
  () => m1.user?.permissions.includes("m1:seats:manage") ?? false,
);

async function loadRooms() {
  loading.value = true;
  error.value = "";
  try {
    rooms.value = await listRooms();
  } catch (cause) {
    error.value = errorMessage(cause, "房间列表暂时无法加载。");
  } finally {
    loading.value = false;
  }
}

async function loadSeats(roomCode: string) {
  if (!canManageSeats.value) {
    seats.value = [];
    return;
  }
  loadingSeats.value = true;
  try {
    seats.value = await listSeats(roomCode);
  } catch (cause) {
    error.value = errorMessage(cause, "座位列表暂时无法加载。");
  } finally {
    loadingSeats.value = false;
  }
}

watch(
  () => selectedRoom.value?.roomCode,
  async (roomCode) => {
    selectedSeat.value = null;
    seats.value = [];
    if (roomCode) await loadSeats(roomCode);
  },
);

async function loadBuildings() {
  buildingError.value = "";
  try {
    buildings.value = await listBuildings();
  } catch (cause) {
    buildingError.value = errorMessage(cause, "楼宇列表暂时无法加载。");
  }
}

onMounted(() => {
  void loadRooms();
  void loadBuildings();
});

async function saveRoom(input: RoomInput) {
  savingRoom.value = true;
  error.value = "";
  success.value = "";
  try {
    const wasEditing = selectedRoom.value !== null;
    selectedRoom.value = wasEditing
      ? await updateRoom(input.roomCode, input)
      : await createRoom(input);
    success.value = wasEditing ? "房间信息已保存。" : "房间已创建。";
    await loadRooms();
    await loadSeats(input.roomCode);
  } catch (cause) {
    error.value = errorMessage(cause, "房间保存失败，请检查输入后重试。");
  } finally {
    savingRoom.value = false;
  }
}

function startNewRoom() {
  selectedRoom.value = null;
  selectedSeat.value = null;
  seats.value = [];
  success.value = "";
  error.value = "";
}

async function saveSeat(input: SeatInput) {
  savingSeat.value = true;
  error.value = "";
  success.value = "";
  try {
    const wasEditing = selectedSeat.value !== null;
    if (wasEditing) await updateSeat(input.seatCode, input);
    else await createSeat(input);
    success.value = wasEditing ? "座位信息已保存。" : "座位已添加。";
    selectedSeat.value = null;
    if (selectedRoom.value) await loadSeats(selectedRoom.value.roomCode);
  } catch (cause) {
    error.value = errorMessage(cause, "座位保存失败，请检查输入后重试。");
  } finally {
    savingSeat.value = false;
  }
}
</script>

<template>
  <section>
    <p class="eyebrow">M1 · ADMINISTRATION</p>
    <WorkspacePageHeading>房间与座位管理</WorkspacePageHeading>
    <p class="muted">房间编码和座位编码会保留历史，停用不会删除原有记录。</p>
    <p v-if="buildingError" class="form-error" role="alert">
      {{ buildingError }}
      <button type="button" class="m1-text-button" @click="loadBuildings">
        重试
      </button>
    </p>
    <p v-if="error" class="form-error" role="alert">{{ error }}</p>
    <p v-if="success" class="m1-success" role="status">{{ success }}</p>

    <div class="m1-admin-grid">
      <section
        class="m1-card"
        aria-labelledby="rooms-heading"
        :aria-busy="loading"
      >
        <div class="m1-card-heading">
          <div>
            <h2 id="rooms-heading">房间</h2>
            <p class="muted" :role="loading ? 'status' : undefined">
              {{ loading ? "正在加载…" : `${rooms.length} 个房间` }}
            </p>
          </div>
          <button
            v-if="canCreateRoom"
            class="m1-secondary-button"
            type="button"
            @click="startNewRoom"
          >
            新建房间
          </button>
        </div>
        <ul v-if="rooms.length" class="m1-record-list">
          <li v-for="room in rooms" :key="room.roomCode">
            <button
              type="button"
              class="m1-record-button"
              :aria-pressed="selectedRoom?.roomCode === room.roomCode"
              @click="selectedRoom = room"
            >
              <span class="m1-record-title"
                >{{ room.name }}
                <small>{{ room.active ? "启用" : "停用" }}</small></span
              >
              <span class="muted"
                >{{ room.roomCode }} ·
                {{ room.allowedDepartmentCode || "不限院系" }}</span
              >
            </button>
          </li>
        </ul>
        <p v-else-if="!loading" class="muted">当前范围内没有房间。</p>
      </section>

      <section class="m1-card" aria-labelledby="room-editor-heading">
        <RoomEditor
          v-if="canCreateRoom || selectedRoom"
          :room="selectedRoom"
          :saving="savingRoom"
          :buildings="buildings"
          @save="saveRoom"
        />
        <div v-else>
          <h2 id="room-editor-heading">选择房间</h2>
          <p class="muted">请选择已分配范围内的房间进行维护。</p>
        </div>
      </section>
    </div>

    <section
      v-if="selectedRoom && canManageSeats"
      class="m1-card m1-seat-panel"
      :aria-busy="loadingSeats"
    >
      <div class="m1-card-heading">
        <div>
          <h2>座位 · {{ selectedRoom.name }}</h2>
          <p class="muted" :role="loadingSeats ? 'status' : undefined">
            {{ loadingSeats ? "正在加载座位…" : `${seats.length} 个座位` }}
          </p>
        </div>
        <button
          class="m1-secondary-button"
          type="button"
          @click="selectedSeat = null"
        >
          添加座位
        </button>
      </div>
      <div class="m1-admin-grid">
        <ul v-if="seats.length" class="m1-record-list">
          <li v-for="seat in seats" :key="seat.seatCode">
            <button
              type="button"
              class="m1-record-button"
              :aria-pressed="selectedSeat?.seatCode === seat.seatCode"
              @click="selectedSeat = seat"
            >
              <span class="m1-record-title"
                >{{ seat.seatCode }}
                <small>{{ seat.active ? "启用" : "停用" }}</small></span
              >
              <span class="muted">{{ seat.outletType }}</span>
            </button>
          </li>
        </ul>
        <p v-else-if="!loadingSeats" class="muted">房间内暂无座位。</p>
        <SeatEditor
          :key="selectedSeat?.seatCode ?? `new-${selectedRoom.roomCode}`"
          :room-code="selectedRoom.roomCode"
          :seat="selectedSeat"
          :saving="savingSeat"
          @save="saveSeat"
        />
      </div>
    </section>
  </section>
</template>
