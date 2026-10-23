package edu.campus.reservation.notification;

import java.time.Clock;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class OutboxDeliveryService {
    private final OutboxRepository outbox;
    private final VerifiedEmailProvider emailProvider;
    private final MailTransport mailTransport;
    private final Clock clock;
    private final int batchSize;
    private final int maxAttempts;
    private final Duration retryDelay;

    public OutboxDeliveryService(OutboxRepository outbox, VerifiedEmailProvider emailProvider, MailTransport mailTransport,
        Clock clock, @Value("${m1.notifications.outbox.batch-size:50}") int batchSize,
        @Value("${m1.notifications.outbox.max-attempts:5}") int maxAttempts,
        @Value("${m1.notifications.outbox.retry-delay:5m}") Duration retryDelay) {
        this.outbox = outbox;
        this.emailProvider = emailProvider;
        this.mailTransport = mailTransport;
        this.clock = clock;
        if (batchSize < 1 || batchSize > 500 || maxAttempts < 1 || maxAttempts > 20
            || retryDelay.isNegative() || retryDelay.isZero()) {
            throw new IllegalStateException("M1 notification batch, retry count, or retry delay is invalid");
        }
        this.batchSize = batchSize;
        this.maxAttempts = maxAttempts;
        this.retryDelay = retryDelay;
    }

    /** Claims rows with SKIP LOCKED and sends inside the claim transaction; SMTP is therefore at-least-once. */
    @Transactional
    public int dispatchReady() {
        if (!mailTransport.isConfigured()) return 0;
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        for (OutboxRepository.PendingMail pending : outbox.lockPendingConfiguration(now, batchSize)) {
            Optional<String> recipient = emailProvider.findVerifiedEmail(pending.username())
                .filter(email -> !email.isBlank() && email.length() <= 320);
            if (recipient.isPresent()) outbox.activate(pending.id(), recipient.get(), now);
            else outbox.deferConfiguration(pending.id(), now.plus(retryDelay));
        }

        int dispatched = 0;
        for (OutboxRepository.PendingMail pending : outbox.lockReady(now, batchSize)) {
            try {
                mailTransport.send(new MailTransport.Email(pending.recipientEmail(), pending.subject(), pending.body()));
                outbox.markSent(pending.id(), now);
                dispatched++;
            } catch (RuntimeException failure) {
                int attempts = pending.attempts() + 1;
                outbox.markFailure(pending.id(), attempts, attempts >= maxAttempts,
                    now.plus(retryDelay), failure.getClass().getSimpleName());
            }
        }
        return dispatched;
    }
}
