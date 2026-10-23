import axios from "axios";
import { defineStore } from "pinia";
import { ref } from "vue";
import { getM1User } from "./api/admin";
import type { M1User } from "./types";

export const useM1Access = defineStore("m1-access", () => {
  const user = ref<M1User | null>(null);
  const ready = ref(false);
  let pending: Promise<void> | null = null;

  async function restore(force = false) {
    if (force) ready.value = false;
    if (ready.value) return;
    if (!pending) {
      pending = (async () => {
        try {
          user.value = await getM1User();
          ready.value = true;
        } catch (error) {
          if (axios.isAxiosError(error) && error.response?.status === 401) {
            user.value = null;
            ready.value = true;
          } else {
            throw error;
          }
        } finally {
          pending = null;
        }
      })();
    }
    await pending;
  }

  function reset() {
    user.value = null;
    ready.value = false;
    pending = null;
  }

  return { user, ready, restore, reset };
});
