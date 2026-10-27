import { defineStore } from "pinia";
import { ref } from "vue";
import { getM2Access } from "./api";
export const useM2Access = defineStore("m2-access", () => {
  const permissions = ref<string[]>([]);
  const ready = ref(false);
  let pending: Promise<void> | null = null;
  let generation = 0;
  async function restore() {
    if (ready.value) return;
    if (!pending) {
      const current = generation;
      pending = getM2Access()
        .then((data) => {
          if (current === generation) {
            permissions.value = data.permissions;
            ready.value = true;
          }
        })
        .finally(() => {
          if (current === generation) pending = null;
        });
    }
    await pending;
  }
  function reset() {
    generation++;
    permissions.value = [];
    ready.value = false;
    pending = null;
  }
  return { permissions, ready, restore, reset };
});
