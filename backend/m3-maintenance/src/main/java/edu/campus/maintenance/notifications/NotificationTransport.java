package edu.campus.maintenance.notifications;

/** Outbound mail boundary. Tests replace this with a recording fake; the default production adapter is SMTP. */
public interface NotificationTransport {
    /** @throws Failure when the transport cannot hand the message to SMTP. */
    void send(String recipient, String subject, String text);

    class Failure extends RuntimeException {
        private final String code;
        private final boolean retryable;
        public Failure(String code, boolean retryable) {
            super(code); this.code = code; this.retryable = retryable;
        }
        public String code() { return code; }
        public boolean retryable() { return retryable; }
    }
}
