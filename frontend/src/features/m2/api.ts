import { api } from "../../shared/api/client";
import type {
  ApplicationInput,
  ApplicationReceipt,
  ClassroomPage,
  ClassroomQuery,
  HourlyClassroomPage,
  HourlyClassroomQuery,
  FaultAdvisory,
} from "./types";
export async function getM2Access() {
  return (await api.get<{ permissions: string[] }>("/m2/access")).data;
}
export async function findClassrooms(
  params: ClassroomQuery,
  signal?: AbortSignal,
) {
  return (await api.get<ClassroomPage>("/m2/classrooms", { params, signal }))
    .data;
}
export async function findClassroomsHourly(
  params: HourlyClassroomQuery,
  signal?: AbortSignal,
) {
  return (
    await api.get<HourlyClassroomPage>("/m2/classrooms/hourly", {
      params,
      signal,
    })
  ).data;
}
export async function getFaultAdvisories(
  roomCodes: string[],
  signal?: AbortSignal,
) {
  const params = new URLSearchParams();
  for (const roomCode of [...new Set(roomCodes)])
    params.append("roomCode", roomCode);
  if (!roomCodes.length) return [] as FaultAdvisory[];
  return (
    await api.get<FaultAdvisory[]>(
      `/m3/fault-advisories?${params.toString()}`,
      {
        signal,
      },
    )
  ).data;
}
export async function submitApplication(input: ApplicationInput, key: string) {
  return (
    await api.post<ApplicationReceipt>("/m2/applications", input, {
      headers: { "Idempotency-Key": key },
    })
  ).data;
}
export async function getApplication(id: string) {
  return (
    await api.get<ApplicationReceipt>(
      "/m2/applications/" + encodeURIComponent(id),
    )
  ).data;
}
export async function recoverApplication(key: string) {
  return (
    await api.get<ApplicationReceipt>(
      "/m2/applications/by-request/" + encodeURIComponent(key),
    )
  ).data;
}
