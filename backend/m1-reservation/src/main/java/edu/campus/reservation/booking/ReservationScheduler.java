package edu.campus.reservation.booking;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import edu.campus.reservation.notification.OutboxDeliveryService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class ReservationScheduler {
    private static final Logger log = LoggerFactory.getLogger(ReservationScheduler.class);

    private final ReservationTransitionService transitions;
    private final OutboxDeliveryService delivery;
    private final Clock clock;

    public ReservationScheduler(ReservationTransitionService transitions, OutboxDeliveryService delivery, Clock clock) {
        this.transitions = transitions;
        this.delivery = delivery;
        this.clock = clock;
    }

    public void runOnce() {
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        for (java.util.UUID bookingId : transitions.findDueBookingIds(now)) {
            try {
                transitions.processDue(bookingId, now);
            } catch (RuntimeException failure) {
                log.warn("M1 scheduler could not process booking event; errorType={}", failure.getClass().getSimpleName());
            }
        }
        try {
            delivery.dispatchReady();
        } catch (RuntimeException failure) {
            log.warn("M1 outbox delivery batch failed; errorType={}", failure.getClass().getSimpleName());
        }
    }
}
