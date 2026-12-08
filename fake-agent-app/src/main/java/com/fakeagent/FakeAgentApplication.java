package com.fakeagent;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class FakeAgentApplication {

    public static void main(String[] args) {
        SpringApplication.run(FakeAgentApplication.class, args);
    }
}
