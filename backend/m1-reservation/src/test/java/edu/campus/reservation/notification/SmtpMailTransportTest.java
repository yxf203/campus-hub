package edu.campus.reservation.notification;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.mockito.Mockito.verify;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class SmtpMailTransportTest {
    @Test
    void sendsThePreparedMessageThroughSpringMailSender() {
        JavaMailSender sender = org.mockito.Mockito.mock(JavaMailSender.class);
        SmtpMailTransport transport = new SmtpMailTransport(sender, "campus@example.test");

        transport.send(new MailTransport.Email("verified@example.test", "预约提醒", "请准时到场。"));

        ArgumentCaptor<SimpleMailMessage> message = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(sender).send(message.capture());
        assertEquals("campus@example.test", message.getValue().getFrom());
        assertArrayEquals(new String[] { "verified@example.test" }, message.getValue().getTo());
        assertEquals("预约提醒", message.getValue().getSubject());
        assertEquals("请准时到场。", message.getValue().getText());
    }
}
