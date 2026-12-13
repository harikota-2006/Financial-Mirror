package org.financialmirror;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(exclude = org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration.class)
@EnableScheduling
public class Mirror {
    public static void main(String[] args) {
        SpringApplication.run(Mirror.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
