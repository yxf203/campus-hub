import { api } from "../../shared/api/client";
export interface Notice {
  id: string;
  source: string;
  type: string;
  title: string;
  content: string;
  object_type: string;
  object_id: string;
  target_path: string;
  occurred_at: string;
  created_at: string;
  read_at: string | null;
}
export async function listNotices(page: number, unreadOnly: boolean) {
  return (
    await api.get<{ items: Notice[]; total: number }>("/notifications", {
      params: { page, pageSize: 20, unreadOnly },
    })
  ).data;
}
export async function readNotice(id: string) {
  await api.post(`/notifications/${id}/read`);
}
