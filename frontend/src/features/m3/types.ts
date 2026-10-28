export type WorkOrderStatus =
  | "REPORTED"
  | "ASSIGNED"
  | "STARTING_REPAIR"
  | "IN_REPAIR"
  | "WAITING_ACCEPTANCE"
  | "RESTORING"
  | "CLOSED"
  | "CANCELLED";

export interface WorkOrder {
  id: string;
  reporterId: number;
  reporterUsername: string;
  roomCode: string;
  title: string;
  description: string;
  priority: "NORMAL" | "URGENT";
  status: WorkOrderStatus;
  version: number;
  assignedUsername: string | null;
  startDeadline: string | null;
  repairDeadline: string | null;
  submittedAt: string | null;
  repairSummary: string | null;
  acceptancePassed: boolean;
  acceptedAt: string | null;
  acceptedBy: number | null;
  rating: number | null;
  evaluation: string | null;
  escalationLevel: number;
  createdAt: string;
  updatedAt: string;
}
export interface Access {
  identity: { id: number; username: string; displayName: string };
  scopes: { role: "DISPATCHER" | "TECHNICIAN" | "MANAGER"; roomCode: string }[];
  capabilities: {
    acceptance: boolean;
    escalation: boolean;
    notifications: boolean;
  };
}
export interface ReportInput {
  roomCode: string;
  title: string;
  description: string;
  priority: "NORMAL" | "URGENT";
}
export interface Detail {
  order: WorkOrder;
  events: {
    id: number;
    eventType: string;
    actorUsername: string;
    detail: string;
    createdAt: string;
  }[];
  resourceTasks: {
    sourceVersion: number;
    desiredState: string;
    state: "PENDING" | "PROCESSING" | "RETRY" | "COMPLETED" | "MANUAL";
    attempts: number;
    lastCode: string | null;
  }[];
}
