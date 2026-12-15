package edu.campus.approval;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class M2Models {
    private M2Models() {}
    public record ApplicationInput(String roomCode, OffsetDateTime startsAt, OffsetDateTime endsAt,
        String activityName, String purpose,
        @com.fasterxml.jackson.databind.annotation.JsonDeserialize(using=StrictIntegerDeserializer.class) Integer expectedAttendees, String remarks) {}
    public record Classroom(String roomCode, String name, boolean active, Integer maxAttendees,
        String availability, List<String> reasons) {}
    public record ClassroomPage(List<Classroom> items, int page, int pageSize, long total, OffsetDateTime checkedAt) {}
    public record AvailabilityConflict(OffsetDateTime startsAt, OffsetDateTime endsAt, String reasonCode) {}
    public record HourlyClassroomQuery(java.time.LocalDate date, String buildingCode, String keyword,
        Integer expectedAttendees, boolean onlyAvailable, int page, int pageSize) {}
    public record HourlyClassroomPage(List<HourlyClassroom> items, int page, int pageSize, long total, OffsetDateTime checkedAt) {}
    public record HourlyClassroom(String buildingCode, String buildingName, String roomCode, String roomName,
        boolean active, Integer maxAttendees, List<HourlyAvailabilitySlot> slots) {}
    public record HourlyAvailabilitySlot(OffsetDateTime startsAt, OffsetDateTime endsAt, String status,
        List<String> reasonCodes, List<PendingApplicationWindow> pendingApplications) {}
    public record PendingApplicationWindow(OffsetDateTime startsAt, OffsetDateTime endsAt) {}
    public record Applicant(long id, String displayNameSnapshot) {}
    public record Application(UUID applicationId, String applicationNo, Applicant applicant, String roomCode,
        String roomNameSnapshot, int maxAttendeesSnapshot, OffsetDateTime startsAt, OffsetDateTime endsAt,
        String activityName, String purpose, int expectedAttendees, String remarks, String status,
        String resourceConfirmation, OffsetDateTime createdAt, OffsetDateTime updatedAt, long version) {}
    public record Submission(Application application, boolean created) {}
}
