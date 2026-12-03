package com.consultai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Application entry point for Project Consult AI platform.
 */
@SpringBootApplication
@EnableAsync
@ConfigurationPropertiesScan
public class ProjectConsultAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(ProjectConsultAiApplication.class, args);
    }
}
