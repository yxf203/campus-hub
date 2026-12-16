package edu.campus.reservation.notification;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

@Configuration(proxyBeanMethods = false)
public class NotificationConfiguration {
    @Bean(name = "taskScheduler")
    @ConditionalOnMissingBean(TaskScheduler.class)
    ThreadPoolTaskScheduler notificationTaskScheduler() {
        // D and M3 have bounded but independent network waits. Neither should stall the
        // reservation lifecycle and existing mail scheduler on Spring's single default thread.
        ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(3);
        scheduler.setThreadNamePrefix("m1-scheduler-");
        return scheduler;
    }

    @Bean
    @ConditionalOnMissingBean(VerifiedEmailProvider.class)
    VerifiedEmailProvider unavailableVerifiedEmailProvider() {
        return username -> java.util.Optional.empty();
    }

    @Bean
    @ConditionalOnProperty(prefix = "m1.notifications.smtp", name = "enabled", havingValue = "true")
    MailTransport smtpMailTransport(JavaMailSender sender,
        @Value("${m1.notifications.smtp.from:}") String from,
        @Value("${spring.mail.host:}") String host) {
        if (from.isBlank() || host.isBlank()) {
            throw new IllegalStateException("M1 SMTP requires M1_NOTIFICATION_FROM and M1_SMTP_HOST");
        }
        return new SmtpMailTransport(sender, from);
    }

    @Bean
    @ConditionalOnMissingBean(MailTransport.class)
    MailTransport disabledMailTransport() {
        return new MailTransport() {
            @Override
            public boolean isConfigured() {
                return false;
            }

            @Override
            public void send(Email email) {
                throw new IllegalStateException("M1 SMTP delivery is not configured");
            }
        };
    }
}
