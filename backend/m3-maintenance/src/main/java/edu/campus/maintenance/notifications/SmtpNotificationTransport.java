package edu.campus.maintenance.notifications;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.mail.MailParseException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/**
 * SMTP adapter, disabled unless M3_SMTP_ENABLED=true and a verified sender address is configured.
 * No message is reported as sent before JavaMail returns without an exception.
 */
@Component
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name = "m3.smtp.enabled", havingValue = "true")
public class SmtpNotificationTransport implements NotificationTransport {
    private final JavaMailSenderImpl sender;
    private final String from;
    public SmtpNotificationTransport(@Value("${m3.smtp.host:}") String host,
        @Value("${m3.smtp.port:587}") int port,
        @Value("${m3.smtp.username:}") String username,
        @Value("${m3.smtp.password:}") String password,
        @Value("${m3.smtp.from:}") String from,
        @Value("${m3.smtp.starttls:true}") boolean starttls,
        @Value("${m3.http-timeout:3s}") java.time.Duration timeout) {
        if (host == null || host.isBlank() || port < 1 || port > 65535)
            throw new IllegalStateException("M3_SMTP_HOST and M3_SMTP_PORT must be configured");
        if (from == null || from.isBlank() || from.length() > 254 || !from.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+"))
            throw new IllegalStateException("M3_SMTP_FROM must be a verified email address");
        long timeoutMs = Math.max(1, Math.min(timeout.toMillis(), 10_000));
        this.from = from;
        this.sender = new JavaMailSenderImpl();
        sender.setHost(host.trim());
        sender.setPort(port);
        sender.setDefaultEncoding("UTF-8");
        if (username != null && !username.isBlank()) {
            sender.setUsername(username);
            sender.setPassword(password == null ? "" : password);
        }
        var properties = sender.getJavaMailProperties();
        properties.put("mail.smtp.auth", Boolean.toString(username != null && !username.isBlank()));
        properties.put("mail.smtp.starttls.enable", Boolean.toString(starttls));
        properties.put("mail.smtp.connectiontimeout", Long.toString(timeoutMs));
        properties.put("mail.smtp.timeout", Long.toString(timeoutMs));
        properties.put("mail.smtp.writetimeout", Long.toString(timeoutMs));
    }
    @Override public void send(String recipient, String subject, String text) {
        if (recipient == null || recipient.length() > 254 || recipient.matches(".*[\\r\\n].*"))
            throw new NotificationTransport.Failure("SMTP_INVALID_RECIPIENT", false);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(recipient);
        message.setSubject(subject);
        message.setText(text);
        try {
            sender.send(message);
        } catch (MailParseException e) {
            throw new NotificationTransport.Failure("SMTP_INVALID_RECIPIENT", false);
        } catch (RuntimeException e) {
            throw new NotificationTransport.Failure("SMTP_ERROR", true);
        }
    }
}
