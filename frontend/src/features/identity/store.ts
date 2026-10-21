import { defineStore } from "pinia";
import { ref } from "vue";
import axios from "axios";
import { api, clearCsrf, refreshCsrf } from "../../shared/api/client";
export interface CurrentUser {
  id: number;
  username: string;
  displayName: string;
  departmentCode: string | null;
  roles: string[];
  permissions: string[];
}
export const useIdentity = defineStore("identity", () => {
  const user = ref<CurrentUser | null>(null);
  const ready = ref(false);
  let pending: Promise<void> | null = null;
  async function restore() {
    if (ready.value) return;
    if (!pending)
      pending = (async () => {
        try {
          user.value = (await api.get<CurrentUser>("/auth/me")).data;
          ready.value = true;
        } catch (error) {
          if (axios.isAxiosError(error) && error.response?.status === 401) {
            user.value = null;
            ready.value = true;
          } else throw error;
        } finally {
          pending = null;
        }
      })();
    await pending;
  }
  async function login(username: string, password: string) {
    await refreshCsrf();
    await api.post("/auth/login", new URLSearchParams({ username, password }));
    clearCsrf();
    ready.value = false;
    await restore();
  }
  async function logout() {
    await refreshCsrf();
    await api.post("/auth/logout");
    user.value = null;
    ready.value = true;
    clearCsrf();
  }
  function expire() {
    user.value = null;
    ready.value = true;
    clearCsrf();
  }
  return { user, ready, restore, login, logout, expire };
});
