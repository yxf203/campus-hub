import { api } from "../../../shared/api/client";
import type {
  M1User,
  Building,
  RoleAssignment,
  RoleAssignmentInput,
  RoleCatalog,
  RoleInput,
  Role,
  Room,
  RoomInput,
  Seat,
  SeatInput,
  StatisticsQuery,
  StatisticsRow,
  StatisticsRoom,
} from "../types";

export async function getM1User() {
  return (await api.get<M1User>("/m1/me")).data;
}

export async function listBuildings() {
  return (await api.get<Building[]>("/m1/buildings")).data;
}

export async function listStatisticsRooms() {
  return (await api.get<StatisticsRoom[]>("/m1/admin/statistics/rooms")).data;
}

export async function listRooms() {
  return (await api.get<Room[]>("/m1/admin/rooms")).data;
}

export async function createRoom(input: RoomInput) {
  return (await api.post<Room>("/m1/admin/rooms", input)).data;
}

export async function updateRoom(roomCode: string, input: RoomInput) {
  return (
    await api.patch<Room>(
      `/m1/admin/rooms/${encodeURIComponent(roomCode)}`,
      input,
    )
  ).data;
}

export async function listSeats(roomCode: string) {
  return (await api.get<Seat[]>("/m1/admin/seats", { params: { roomCode } }))
    .data;
}

export async function createSeat(input: SeatInput) {
  return (await api.post<Seat>("/m1/admin/seats", input)).data;
}

export async function updateSeat(seatCode: string, input: SeatInput) {
  return (
    await api.patch<Seat>(
      `/m1/admin/seats/${encodeURIComponent(seatCode)}`,
      input,
    )
  ).data;
}

export async function getRoleCatalog() {
  return (await api.get<RoleCatalog>("/m1/admin/roles")).data;
}

export async function createRole(input: RoleInput) {
  return (await api.post<Role>("/m1/admin/roles", input)).data;
}

export async function listRoleAssignments() {
  return (await api.get<RoleAssignment[]>("/m1/admin/role-assignments")).data;
}

export async function saveRoleAssignment(input: RoleAssignmentInput) {
  return (await api.put<RoleAssignment>("/m1/admin/role-assignments", input))
    .data;
}

export async function getM1Statistics(query: StatisticsQuery) {
  return (
    await api.get<StatisticsRow[]>("/m1/admin/statistics", { params: query })
  ).data;
}
