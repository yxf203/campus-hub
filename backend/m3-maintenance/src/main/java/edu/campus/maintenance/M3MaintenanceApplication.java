package edu.campus.maintenance;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class M3MaintenanceApplication {
    public static void main(String[] args) { SpringApplication.run(M3MaintenanceApplication.class, args); }
    @Bean Clock clock() { return Clock.systemUTC(); }
}
