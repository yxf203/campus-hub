export interface M1User {
  id: number;
  username: string;
  displayName: string;
  departmentCode: string | null;
  roles: string[];
  permissions: string[];
  roomScopes: string[];
}

export interface OpeningWindow {
  dayOfWeek: number;
  opensAt: string;
  closesAt: string;
}

export interface Building {
  buildingCode: string;
  buildingName: string;
}

export interface Room {
  roomCode: string;
  name: string;
  active: boolean;
  allowedDepartmentCode: string | null;
  openingWindows: OpeningWindow[];
  buildingCode?: string | null;
  buildingName?: string | null;
}

export type RoomInput = Omit<Room, "buildingName"> & { seatCount?: number };

export type OutletType = "NONE" | "FIXED" | "MOVABLE_RAIL";

export interface Seat {
  seatCode: string;
  roomCode: string;
  active: boolean;
  outletType: OutletType;
}

export type SeatInput = Omit<Seat, never>;

export interface Role {
  code: string;
  name: string;
  permissions: string[];
}

export interface RoleCatalog {
  permissions: string[];
  roles: Role[];
}

export interface RoleInput {
  code: string;
  name: string;
  permissions: string[];
}

export interface RoleAssignment {
  username: string;
  roleCodes: string[];
  roomScopes: string[];
}

export interface RoleAssignmentInput extends RoleAssignment {}

export interface AvailabilityQuery {
  date: string;
  startsAt: string;
  durationHours: number;
}

export interface RoomAvailability {
  roomCode: string;
  name: string;
  availableSeatCount: number;
}

export interface SeatAvailability extends Seat {
  roomName: string;
}

export interface SeatAvailabilityQuery extends AvailabilityQuery {
  roomCode?: string;
  outletType?: OutletType;
}

export interface CreateBookingInput {
  seatCode: string;
  startsAt: string;
  endsAt: string;
  riskConfirmationToken?: string | null;
}

export interface Booking {
  id: string;
  roomCode: string;
  seatCode: string;
  startsAt: string;
  endsAt: string;
  status:
    | "RESERVED"
    | "CHECKED_IN"
    | "CANCELLED"
    | "CANCELLED_EXTERNAL"
    | "NO_SHOW"
    | "COMPLETED";
  createdAt: string;
  checkedInAt: string | null;
  cancellationSource: string | null;
}

export interface DailyCheckInCode {
  roomCode: string;
  code: string;
  localDate: string;
}

export interface StatisticsQuery {
  from: string;
  to: string;
  roomCode?: string;
  buildingCode?: string;
}

export interface StatisticsRoom {
  roomCode: string;
  buildingCode: string | null;
  buildingName: string | null;
}

export interface StatisticsRow {
  date: string;
  roomCode: string;
  openSeatHours: number;
  reservedSeatHours: number;
  utilization: number;
  checkInRate: number;
  cancellations: number;
  noShows: number;
  buildingCode?: string | null;
  buildingName?: string | null;
}
