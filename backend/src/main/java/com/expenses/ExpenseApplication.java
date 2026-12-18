package com.expenses;

import java.util.TimeZone;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication
public class ExpenseApplication {
    public static void main(String[] args) {
        // Some Windows JVMs use this legacy alias, which the PostgreSQL image rejects.
        if ("Asia/Calcutta".equals(TimeZone.getDefault().getID())) {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
        }
        SpringApplication.run(ExpenseApplication.class, args);
    }
}
