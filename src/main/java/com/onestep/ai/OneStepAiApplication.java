package com.onestep.ai;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * 한걸음(OneStep) 독립 AI 서버(:8081) 엔트리포인트.
 */
@SpringBootApplication
@EnableAsync
@ConfigurationPropertiesScan
public class OneStepAiApplication {

    public static void main(String[] args) {
        SpringApplication.run(OneStepAiApplication.class, args);
    }
}
