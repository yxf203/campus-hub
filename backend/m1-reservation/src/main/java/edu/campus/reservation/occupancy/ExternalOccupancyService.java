package edu.campus.reservation.occupancy;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.booking.BookingLifecycleRepository.LockedBooking;
import edu.campus.reservation.infrastructure.RoomSeatLockingRepository;
import edu.campus.reservation.notification.NotificationOutboxService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExternalOccupancyService {
    public record OccupancyUpdate(String roomCode, String state, OffsetDateTime startsAt,
        OffsetDateTime endsAt, String reason, long sourceVersion) {}
    public record OccupancyView(String source, String sourceId, long sourceVersion, String roomCode,
        String state, OffsetDateTime startsAt, OffsetDateTime endsAt) {}

    private static final Set<String> SOURCES = Set.of("M2", "M3");
    private static final Set<String> STATES = Set.of("ACTIVE", "RELEASED");

    private final ExternalOccupancyRepository occupancy;
    private final RoomSeatLockingRepository locking;
    private final NotificationOutboxService notifications;
    private final Clock clock;

    public ExternalOccupancyService(ExternalOccupancyRepository occupancy, RoomSeatLockingRepository locking,
        NotificationOutboxService notifications, Clock clock) {
        this.occupancy = occupancy;
        this.locking = locking;
        this.notifications = notifications;
        this.clock = clock;
    }

    @Transactional
    public OccupancyView update(String source, String sourceId, OccupancyUpdate input) {
        validate(source, sourceId, input);
        String normalizedSourceId = sourceId.trim();
        String roomCode = input.roomCode().trim();
        String reason = input.reason().trim();

        // Serialize a source record before taking room locks. All writers for this key use this lock,
        // while booking writers only take room -> seat -> booking locks.
        occupancy.lockSource(source, normalizedSourceId);
        ExternalOccupancyRepository.Block previous = occupancy.findForUpdate(source, normalizedSourceId);
        ExternalOccupancyRepository.Block next = new ExternalOccupancyRepository.Block(source, normalizedSourceId,
            input.sourceVersion(), roomCode, input.state(), input.startsAt(), input.endsAt(), reason);

        if (previous != null && input.sourceVersion() == previous.sourceVersion()) {
            if (samePayload(previous, next)) return view(previous);
            throw conflict("同一来源版本不能修改占用内容");
        }
        if (previous != null && input.sourceVersion() < previous.sourceVersion()) {
            throw conflict("来源版本过旧，未应用占用更新");
        }

        Set<String> roomsToLock = new LinkedHashSet<>();
        if (previous != null) roomsToLock.add(previous.roomCode());
        roomsToLock.add(roomCode);
        for (String code : roomsToLock.stream().sorted(Comparator.naturalOrder()).toList()) locking.lockRoom(code);
        for (String code : roomsToLock.stream().sorted(Comparator.naturalOrder()).toList()) locking.lockSeatsInRoom(code);

        occupancy.save(next);
        if ("ACTIVE".equals(input.state())) {
            OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
            List<LockedBooking> conflicts = occupancy.findOverlappingBookings(roomCode, input.startsAt(), input.endsAt());
            for (LockedBooking booking : conflicts) {
                if (occupancy.cancelExternal(booking, now)) {
                    notifications.enqueueExternalCancellation(booking, source, normalizedSourceId,
                        input.sourceVersion(), reason);
                }
            }
        }
        return view(next);
    }

    private void validate(String source, String sourceId, OccupancyUpdate input) {
        if (!SOURCES.contains(source)) throw invalid("占用来源必须是 M2 或 M3");
        if (sourceId == null || sourceId.isBlank() || sourceId.trim().length() > 128) {
            throw invalid("来源记录 ID 必填且不能超过 128 个字符");
        }
        if (input == null || input.roomCode() == null || input.roomCode().isBlank()
            || input.roomCode().trim().length() > 64 || !STATES.contains(input.state())
            || input.startsAt() == null || input.reason() == null || input.reason().isBlank()
            || input.reason().trim().length() > 500 || input.sourceVersion() < 1
            || (input.endsAt() != null && !input.endsAt().isAfter(input.startsAt()))) {
            throw invalid("房间、状态、有效时间、原因和正数版本号必须有效");
        }
    }

    private boolean samePayload(ExternalOccupancyRepository.Block first, ExternalOccupancyRepository.Block second) {
        return first.roomCode().equals(second.roomCode()) && first.state().equals(second.state())
            && first.startsAt().toInstant().equals(second.startsAt().toInstant())
            && (first.endsAt() == null ? second.endsAt() == null : second.endsAt() != null
                && first.endsAt().toInstant().equals(second.endsAt().toInstant()))
            && MessageDigest.isEqual(first.reason().getBytes(StandardCharsets.UTF_8), second.reason().getBytes(StandardCharsets.UTF_8));
    }

    private OccupancyView view(ExternalOccupancyRepository.Block block) {
        return new OccupancyView(block.source(), block.sourceId(), block.sourceVersion(), block.roomCode(),
            block.state(), block.startsAt(), block.endsAt());
    }

    private M1ApiException invalid(String message) {
        return new M1ApiException(400, "INVALID_INPUT", message);
    }

    private M1ApiException conflict(String message) {
        return new M1ApiException(409, "CONFLICT", message);
    }
}
