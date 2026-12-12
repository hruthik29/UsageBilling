package dev.meterline;

import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class Meterline {

    public static void main(String[] args) {
        SpringApplication.run(Meterline.class, args);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
