package edu.campus.reservation.notification;

public interface MailTransport {
    record Email(String recipient, String subject, String body) {}

    boolean isConfigured();

    void send(Email email);
}
