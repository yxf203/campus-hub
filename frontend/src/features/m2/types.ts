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
