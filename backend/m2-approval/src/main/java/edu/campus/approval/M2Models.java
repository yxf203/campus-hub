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
    public record Applicant(long id, String displayNameSnapshot) {}
    public record Application(UUID applicationId, String applicationNo, Applicant applicant, String roomCode,
        String roomNameSnapshot, int maxAttendeesSnapshot, OffsetDateTime startsAt, OffsetDateTime endsAt,
        String activityName, String purpose, int expectedAttendees, String remarks, String status,
        String resourceConfirmation, OffsetDateTime createdAt, OffsetDateTime updatedAt, long version) {}
    public record Submission(Application application, boolean created) {}
}
