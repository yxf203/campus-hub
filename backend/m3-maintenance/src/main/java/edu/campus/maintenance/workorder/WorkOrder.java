package edu.campus.maintenance.workorder;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.UUID;

public record WorkOrder(UUID id, long reporterId, String reporterUsername, String roomCode,
    String title, String description, String priority, String status, long version, String assignedUsername,
    OffsetDateTime assignedAt, OffsetDateTime startDeadline, OffsetDateTime repairStartedAt,
    OffsetDateTime repairDeadline, String repairSummary, OffsetDateTime submittedAt,
    boolean acceptancePassed, OffsetDateTime acceptedAt, Long acceptedBy, Integer rating, Long ratingBy,
    OffsetDateTime ratedAt, String evaluation,
    int escalationLevel, long resourceVersion, OffsetDateTime blockStartsAt,
    OffsetDateTime createdAt, OffsetDateTime updatedAt, Long dispatcherId, String dispatcherUsername,
    OffsetDateTime priorityDecidedAt, String assignmentType, String externalProvider) {
    public static WorkOrder map(ResultSet r, int n) throws SQLException {
        return new WorkOrder(r.getObject("id", UUID.class), r.getLong("reporter_id"), r.getString("reporter_username"),
            r.getString("room_code"), r.getString("title"), r.getString("description"), r.getString("priority"),
            r.getString("status"), r.getLong("version"), r.getString("assigned_username"), time(r, "assigned_at"),
            time(r, "start_deadline"), time(r, "repair_started_at"), time(r, "repair_deadline"),
            r.getString("repair_summary"), time(r, "submitted_at"), r.getBoolean("acceptance_passed"),
            time(r, "accepted_at"), (Long) r.getObject("accepted_by"), (Integer) r.getObject("rating", Integer.class),
            (Long) r.getObject("rating_by"), time(r, "rated_at"), r.getString("evaluation"), r.getInt("escalation_level"), r.getLong("resource_version"),
            time(r, "block_starts_at"), time(r, "created_at"), time(r, "updated_at"), (Long) r.getObject("dispatcher_id"),
            r.getString("dispatcher_username"), time(r, "priority_decided_at"),
            r.getString("assignment_type"), r.getString("external_provider"));
    }
    private static OffsetDateTime time(ResultSet r, String column) throws SQLException { return r.getObject(column, OffsetDateTime.class); }
}
