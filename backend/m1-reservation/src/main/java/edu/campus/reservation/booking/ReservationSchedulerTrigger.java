package edu.campus.reservation.booking;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "m1.scheduler.enabled", havingValue = "true", matchIfMissing = true)
public class ReservationSchedulerTrigger {
    private final ReservationScheduler scheduler;

    public ReservationSchedulerTrigger(ReservationScheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Scheduled(fixedDelayString = "${m1.scheduler.fixed-delay:60000}")
    public void tick() {
        scheduler.runOnce();
    }
}
