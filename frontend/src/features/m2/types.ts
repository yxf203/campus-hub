export interface Classroom {
  roomCode: string;
  name: string;
  active: boolean;
  maxAttendees: number | null;
  availability: "AVAILABLE" | "UNAVAILABLE";
  reasons: string[];
}
export interface ClassroomQuery {
  startsAt: string;
  endsAt: string;
  keyword?: string;
  roomCode?: string;
  expectedAttendees?: number;
  onlyAvailable?: boolean;
  page?: number;
  pageSize?: number;
}
export interface ClassroomPage {
  items: Classroom[];
  page: number;
  pageSize: number;
  total: number;
  checkedAt: string;
}
export type HourlyStatus =
  "AVAILABLE" | "PENDING_APPLICATION" | "BOOKED" | "UNAVAILABLE";
export interface PendingApplicationWindow {
  startsAt: string;
  endsAt: string;
}
export interface HourlyAvailabilitySlot {
  startsAt: string;
  endsAt: string;
  status: HourlyStatus;
  reasonCodes: string[];
  pendingApplications: PendingApplicationWindow[];
}
export interface HourlyClassroom {
  buildingCode: "JA" | "JB";
  buildingName: string;
  roomCode: string;
  roomName: string;
  active: boolean;
  maxAttendees: number | null;
  slots: HourlyAvailabilitySlot[];
}
export interface HourlyClassroomQuery {
  date: string;
  buildingCode: "JA" | "JB";
  roomCode?: string;
  keyword?: string;
  expectedAttendees?: number;
  onlyAvailable?: boolean;
  page?: number;
  pageSize?: number;
}
export interface HourlyClassroomPage {
  items: HourlyClassroom[];
  page: number;
  pageSize: number;
  total: number;
  checkedAt: string;
}
export interface FaultAdvisory {
  roomCode: string;
  faultSummary: string;
  reportedAt: string;
}
export interface AvailabilityConflict {
  startsAt: string;
  endsAt: string;
  reasonCode: string;
}
export interface ApplicationInput {
  roomCode: string;
  startsAt: string;
  endsAt: string;
  activityName: string;
  purpose: string;
  expectedAttendees: number;
  remarks: string;
}
export interface ApplicationReceipt extends ApplicationInput {
  applicationId: string;
  applicationNo: string;
  applicant: { id: number; displayNameSnapshot: string };
  roomNameSnapshot: string;
  maxAttendeesSnapshot: number;
  status: string;
  resourceConfirmation: string;
  createdAt: string;
  updatedAt: string;
  version: number;
}
