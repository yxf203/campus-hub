import axios from "axios";
import { api } from "../../shared/api/client";
import type {
  Access,
  Assignees,
  Detail,
  ReportInput,
  Room,
  WorkOrder,
} from "./types";

export const getAccess = async () => (await api.get<Access>("/m3/me")).data;
export const getRooms = async () => (await api.get<Room[]>("/m3/rooms")).data;
export const getOrders = async (offset = 0, awaitingMyAcceptance = false) =>
  (
    await api.get<WorkOrder[]>("/m3/work-orders", {
      params: { limit: 50, offset, awaitingMyAcceptance },
    })
  ).data;
export const getDetail = async (id: string) =>
  (await api.get<Detail>(`/m3/work-orders/${id}`)).data;
export const getAssignees = async (roomCode: string) =>
  (await api.get<Assignees>("/m3/assignees", { params: { roomCode } })).data;

async function write<T>(
  path: string,
  data: unknown,
  headers: Record<string, string> = {},
): Promise<T> {
  for (let attempt = 0; ; attempt++) {
    const token = (await api.get<{ token: string }>("/m3/csrf")).data.token;
    try {
      return (
        await api.post<T>(path, data, {
          headers: { ...headers, "X-M3-CSRF": token },
        })
      ).data;
    } catch (error) {
      if (
        attempt === 0 &&
        axios.isAxiosError(error) &&
        error.response?.status === 403 &&
        error.response?.data?.code === "M3_CSRF_INVALID"
      )
        continue;
      throw error;
    }
  }
}
export const report = (input: ReportInput, key: string) =>
  write<WorkOrder>("/m3/work-orders", input, { "Idempotency-Key": key });
export const change = (
  order: WorkOrder,
  action:
    "assign" | "start" | "repair-notes" | "submit" | "cancel" | "sync/retry",
  extra: Record<string, unknown> = {},
) =>
  write<WorkOrder>(
    `/m3/work-orders/${order.id}/${action}`,
    action === "sync/retry" ? {} : { ...extra, expectedVersion: order.version },
  );
export interface AcceptanceDecision {
  passed: boolean;
  /** Only the historical reporter form sends a rating; new orders rate afterwards. */
  rating: number | null;
  evaluation: string | null;
}
export const accept = (order: WorkOrder, decision: AcceptanceDecision) =>
  write<WorkOrder>(`/m3/work-orders/${order.id}/acceptance`, {
    ...decision,
    expectedVersion: order.version,
  });
export const rate = (order: WorkOrder, rating: number) =>
  write<WorkOrder>(`/m3/work-orders/${order.id}/rating`, {
    rating,
    expectedVersion: order.version,
  });
export const getTodoSummary = async () =>
  (await api.get<{ todoCount: number }>("/m3/todos/summary")).data;
