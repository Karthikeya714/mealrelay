package com.mealrelay;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Replaces the mail sender with one that records messages. Imported by the base class of the integration tests. */
@TestConfiguration
public class TestMailConfig {

    @Bean
    @Primary
    RecordingMailGateway recordingMailGateway() {
        return new RecordingMailGateway();
    }
}
