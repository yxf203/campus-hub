import { api } from "../../../shared/api/client";

export interface Building {
  buildingCode: string;
  buildingName: string;
}

export interface HourlySlot {
  hour: number;
  totalSeats: number;
  availableSeats: number;
  available: boolean;
  selectable: boolean;
  reason: string | null;
}

export interface HourlyRoom {
  roomCode: string;
  name: string;
  buildingCode: string | null;
  buildingName: string | null;
  slots: HourlySlot[];
}

export interface HourlyRooms {
  maxContinuousHours: number;
  rooms: HourlyRoom[];
}

export interface MapSeat {
  seatCode: string;
  outletType: "NONE" | "FIXED" | "MOVABLE_RAIL";
  status: "AVAILABLE" | "OCCUPIED" | "DISABLED" | "UNAVAILABLE";
}

export interface SeatMap {
  roomCode: string;
  roomName: string;
  buildingName: string | null;
  seats: MapSeat[];
}

export interface FaultAdvisory {
  roomCode: string;
  faultSummary: string;
  reportedAt: string;
}

export interface RiskWindow {
  roomCode: string;
  startsAt: string;
  endsAt: string;
  status: "PENDING_REVIEW" | "APPROVED_AWAITING_RESOURCE_CONFIRMATION";
}

export interface RiskSnapshot {
  windows: RiskWindow[];
  confirmationToken: string | null;
}

export async function listBuildings() {
  return (await api.get<Building[]>("/m1/buildings")).data;
}

export async function listHourlyRooms(
  date: string,
  buildingCode: string,
  signal?: AbortSignal,
) {
  return (
    await api.get<HourlyRooms>("/m1/availability/hourly", {
      params: { date, buildingCode },
      signal,
    })
  ).data;
}

export async function listDayRisks(
  date: string,
  buildingCode: string,
  signal?: AbortSignal,
) {
  return (
    await api.get<Record<string, RiskWindow[]>>("/m1/availability/risk-day", {
      params: { date, buildingCode },
      signal,
    })
  ).data;
}

export async function getRiskSnapshot(
  date: string,
  roomCode: string,
  start: number,
  durationHours: number,
  signal?: AbortSignal,
) {
  return (
    await api.get<RiskSnapshot>("/m1/availability/risk-window", {
      params: {
        date,
        roomCode,
        startsAt: `${date}T${String(start).padStart(2, "0")}:00:00+08:00`,
        durationHours,
      },
      signal,
    })
  ).data;
}

export async function listSeatMap(
  date: string,
  roomCode: string,
  start: number,
  durationHours: number,
  signal?: AbortSignal,
) {
  return (
    await api.get<SeatMap>("/m1/availability/seats", {
      params: {
        date,
        roomCode,
        startsAt: `${date}T${String(start).padStart(2, "0")}:00:00+08:00`,
        durationHours,
      },
      signal,
    })
  ).data;
}

export async function listFaultAdvisories(
  roomCodes: string[],
  signal?: AbortSignal,
) {
  const unique = [...new Set(roomCodes)];
  if (!unique.length) return [] as FaultAdvisory[];
  const pages = [] as FaultAdvisory[];
  for (let start = 0; start < unique.length; start += 100) {
    const params = new URLSearchParams();
    unique
      .slice(start, start + 100)
      .forEach((roomCode) => params.append("roomCode", roomCode));
    pages.push(
      ...(
        await api.get<FaultAdvisory[]>(`/m3/fault-advisories?${params}`, {
          signal,
        })
      ).data,
    );
  }
  return pages;
}
