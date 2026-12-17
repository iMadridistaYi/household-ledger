package com.family.finance;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class HouseholdApplication {
    public static void main(String[] args) {
        SpringApplication.run(HouseholdApplication.class, args);
    }
}
