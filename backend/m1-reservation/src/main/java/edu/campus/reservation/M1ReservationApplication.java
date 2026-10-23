package edu.campus.reservation;

import java.time.Clock;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.context.annotation.Bean;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class M1ReservationApplication {
    public static void main(String[] args) {
        SpringApplication.run(M1ReservationApplication.class, args);
    }

    @Bean
    Clock m1Clock() {
        return Clock.systemUTC();
    }
}
