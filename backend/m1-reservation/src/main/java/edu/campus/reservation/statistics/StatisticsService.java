package edu.campus.reservation.statistics;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import edu.campus.reservation.application.M1ApiException;
import edu.campus.reservation.statistics.StatisticsRepository.BookingMetric;
import edu.campus.reservation.statistics.StatisticsRepository.ExternalBlock;
import edu.campus.reservation.statistics.StatisticsRepository.RoomDay;
import edu.campus.reservation.statistics.StatisticsRepository.RoomInfo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class StatisticsService {
    public record StatisticsRow(LocalDate date, String roomCode, double openSeatHours, double reservedSeatHours,
        double utilization, double checkInRate, long cancellations, long noShows,
        String buildingCode, String buildingName) {}

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final long MAX_RANGE_DAYS = 366;

    private final StatisticsRepository repository;
    private final Clock clock;

    public StatisticsService(StatisticsRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<StatisticsRow> list(LocalDate from, LocalDate to, String requestedRoom, String requestedBuilding,
        List<String> roomScopes, boolean global) {
        if (from == null || to == null || to.isBefore(from)
            || ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS || to.equals(LocalDate.MAX)) {
            throw invalid("统计日期范围无效，最多可查询连续 366 天");
        }
        String roomFilter = normalizeRoom(requestedRoom);
        Set<String> scopes = Set.copyOf(roomScopes);
        if (roomFilter != null && !global && !scopes.contains(roomFilter)) throw forbidden();

        List<RoomInfo> rooms = rooms(requestedBuilding, roomScopes, global).stream()
            .filter(room -> roomFilter == null || roomFilter.equals(room.roomCode())).toList();
        List<String> roomCodes = rooms.stream().map(RoomInfo::roomCode).toList();
        if (roomCodes.isEmpty()) return List.of();
        Map<String, RoomInfo> roomInfo = new HashMap<>();
        rooms.forEach(room -> roomInfo.put(room.roomCode(), room));

        OffsetDateTime rangeStart = from.atStartOfDay(SHANGHAI).toOffsetDateTime();
        OffsetDateTime rangeEnd = to.plusDays(1).atStartOfDay(SHANGHAI).toOffsetDateTime();
        Map<Key, Aggregate> aggregates = new HashMap<>();
        for (RoomDay roomDay : repository.findRoomDays(from, to, roomCodes)) {
            Key key = new Key(roomDay.date(), roomDay.roomCode());
            Aggregate aggregate = aggregates.computeIfAbsent(key, ignored -> new Aggregate(roomDay.roomActive()));
            aggregate.roomActive = roomDay.roomActive();
            aggregate.activeSeatCount = roomDay.roomActive() ? roomDay.activeSeatCount() : 0;
            if (roomDay.opensAt() != null && roomDay.closesAt() != null) {
                Instant open = roomDay.date().atTime(roomDay.opensAt()).atZone(SHANGHAI).toInstant();
                Instant close = roomDay.date().atTime(roomDay.closesAt()).atZone(SHANGHAI).toInstant();
                if (close.isAfter(open)) aggregate.openIntervals.add(new Range(open, close));
            }
        }

        Map<String, List<Range>> blocksByRoom = new HashMap<>();
        for (ExternalBlock block : repository.findOccupiedIntervals(rangeStart, rangeEnd, roomCodes)) {
            Instant end = block.endsAt() == null ? Instant.MAX : block.endsAt().toInstant();
            blocksByRoom.computeIfAbsent(block.roomCode(), ignored -> new ArrayList<>())
                .add(new Range(block.startsAt().toInstant(), end));
        }

        Instant now = clock.instant();
        for (BookingMetric booking : repository.findBookings(rangeStart, rangeEnd, roomCodes)) {
            LocalDate date = booking.startsAt().atZoneSameInstant(SHANGHAI).toLocalDate();
            Aggregate aggregate = aggregates.get(new Key(date, booking.roomCode()));
            if (aggregate == null) continue;
            String status = booking.status();
            boolean cancelled = status.equals("CANCELLED") || status.equals("CANCELLED_EXTERNAL");
            boolean cancelledBeforeStart = cancelled && booking.cancelledAt() != null
                && booking.cancelledAt().toInstant().isBefore(booking.startsAt().toInstant());
            if (cancelled) aggregate.cancellations++;
            if (status.equals("NO_SHOW")) aggregate.noShows++;
            if (!booking.startsAt().toInstant().isAfter(now) && !cancelledBeforeStart) {
                aggregate.startedBookings++;
                if (booking.checkedInAt() != null) aggregate.checkedInBookings++;
            }

            if (!booking.roomActive() || !booking.seatActive() || cancelledBeforeStart) continue;
            Instant effectiveEnd = effectiveEnd(booking);
            Instant startsAt = booking.startsAt().toInstant();
            if (!effectiveEnd.isAfter(startsAt)) continue;
            aggregate.reservedSeatHours += openHoursForBooking(new Range(startsAt, effectiveEnd),
                aggregate.openIntervals, blocksByRoom.getOrDefault(booking.roomCode(), List.of()));
        }

        return aggregates.entrySet().stream().sorted(Map.Entry.comparingByKey(Comparator
                .comparing(Key::date).thenComparing(Key::roomCode)))
            .map(entry -> {
                Aggregate aggregate = entry.getValue();
                List<Range> blocks = blocksByRoom.getOrDefault(entry.getKey().roomCode(), List.of());
                double openHours = aggregate.roomActive
                    ? aggregate.openIntervals.stream().mapToDouble(interval -> openHours(interval, blocks)).sum()
                        * aggregate.activeSeatCount
                    : 0;
                double reserved = roundHours(aggregate.reservedSeatHours);
                double open = roundHours(openHours);
                return new StatisticsRow(entry.getKey().date(), entry.getKey().roomCode(), open, reserved,
                    open == 0 ? 0 : roundRatio(reserved / open),
                    aggregate.startedBookings == 0 ? 0
                        : roundRatio((double) aggregate.checkedInBookings / aggregate.startedBookings),
                    aggregate.cancellations, aggregate.noShows,
                    roomInfo.get(entry.getKey().roomCode()).buildingCode(),
                    roomInfo.get(entry.getKey().roomCode()).buildingName());
            }).toList();
    }

    @Transactional(readOnly = true)
    public List<RoomInfo> rooms(String requestedBuilding, List<String> roomScopes, boolean global) {
        String building = requestedBuilding == null || requestedBuilding.isBlank() ? null : requestedBuilding.trim();
        if (building != null && !building.matches("[A-Z]{2}")) throw invalid("楼宇代码无效");
        Set<String> scopes = Set.copyOf(roomScopes);
        return repository.allRooms().stream()
            .filter(room -> global || scopes.contains(room.roomCode()))
            .filter(room -> building == null || building.equals(room.buildingCode()))
            .toList();
    }

    private Instant effectiveEnd(BookingMetric booking) {
        Instant end = booking.endsAt().toInstant();
        Instant cancellation = switch (booking.status()) {
            case "NO_SHOW" -> booking.cancelledAt() == null ? end : booking.cancelledAt().toInstant();
            case "CANCELLED_EXTERNAL" -> booking.externalCancelledAt() == null
                ? booking.cancelledAt() == null ? end : booking.cancelledAt().toInstant()
                : booking.externalCancelledAt().toInstant();
            default -> end;
        };
        return cancellation.isBefore(end) ? cancellation : end;
    }

    private double openHoursForBooking(Range booking, List<Range> openings, List<Range> blocks) {
        double result = 0;
        for (Range opening : openings) {
            Instant start = max(booking.start(), opening.start());
            Instant end = min(booking.end(), opening.end());
            if (end.isAfter(start)) result += openHours(new Range(start, end), blocks);
        }
        return result;
    }

    private double openHours(Range interval, List<Range> blocks) {
        List<Range> clipped = blocks.stream()
            .map(block -> new Range(max(interval.start(), block.start()), min(interval.end(), block.end())))
            .filter(block -> block.end().isAfter(block.start()))
            .sorted(Comparator.comparing(Range::start)).toList();
        Instant blockedUntil = interval.start();
        double blockedSeconds = 0;
        for (Range block : clipped) {
            Instant start = max(block.start(), blockedUntil);
            if (block.end().isAfter(start)) {
                blockedSeconds += Duration.between(start, block.end()).toNanos() / 1_000_000_000.0;
                blockedUntil = block.end();
            }
        }
        double totalSeconds = Duration.between(interval.start(), interval.end()).toNanos() / 1_000_000_000.0;
        return Math.max(0, totalSeconds - blockedSeconds) / 3600.0;
    }

    private String normalizeRoom(String roomCode) {
        if (roomCode == null || roomCode.isBlank()) return null;
        String value = roomCode.trim();
        if (value.length() > 64) throw invalid("房间编码不能超过 64 个字符");
        return value;
    }

    private Instant min(Instant first, Instant second) { return first.isBefore(second) ? first : second; }
    private Instant max(Instant first, Instant second) { return first.isAfter(second) ? first : second; }
    private double roundHours(double value) { return Math.round(value * 10_000.0) / 10_000.0; }
    private double roundRatio(double value) { return Math.round(value * 10_000.0) / 10_000.0; }

    private M1ApiException invalid(String message) {
        return new M1ApiException(400, "INVALID_INPUT", message);
    }

    private M1ApiException forbidden() {
        return new M1ApiException(403, "FORBIDDEN", "你没有查看此房间统计的权限");
    }

    private record Key(LocalDate date, String roomCode) {}
    private record Range(Instant start, Instant end) {}

    private static final class Aggregate {
        private boolean roomActive;
        private int activeSeatCount;
        private final List<Range> openIntervals = new ArrayList<>();
        private double reservedSeatHours;
        private long startedBookings;
        private long checkedInBookings;
        private long cancellations;
        private long noShows;

        private Aggregate(boolean roomActive) { this.roomActive = roomActive; }
    }
}
