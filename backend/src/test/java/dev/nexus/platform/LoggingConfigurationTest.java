/*
 * The JSON (ECS) log file is opt-in: application.yml sets `logging.file.name: ${NEXUS_LOG_FILE:}`, and Spring Boot
 * writes a file only when that resolves to a non-empty value. These tests load the REAL application.yml and resolve
 * the log file with LogFile.get, which is exactly what Spring Boot's LoggingApplicationListener does at start-up.
 *
 * Why it matters: `mvn spring-boot:run`, the tests and CI must not write logs/backend.json, while
 * scripts/start-nexus.ps1 (which sets NEXUS_LOG_FILE) must.
 */
package dev.nexus.platform;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.logging.LogFile;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

class LoggingConfigurationTest {

    /**
     * An environment holding only application.yml (plus what a test sets), never the real process environment, so
     * the result does not depend on whether the developer's shell happens to have NEXUS_LOG_FILE set.
     */
    private static MockEnvironment applicationYml() throws IOException {
        MockEnvironment env = new MockEnvironment();
        for (PropertySource<?> source : new YamlPropertySourceLoader()
                .load("application.yml", new ClassPathResource("application.yml"))) {
            env.getPropertySources().addLast(source);
        }
        return env;
    }

    @Test
    void noLogFileWhenNexusLogFileIsUnset() throws IOException {
        MockEnvironment env = applicationYml();

        assertThat(env.getProperty("logging.file.name")).isEmpty();
        assertThat(LogFile.get(env)).isNull();
    }

    @Test
    void noLogFileWhenNexusLogFileIsSetButEmpty() throws IOException {
        MockEnvironment env = applicationYml().withProperty("NEXUS_LOG_FILE", "");

        assertThat(LogFile.get(env)).isNull();
    }

    @Test
    void logFileIsWrittenWhenNexusLogFileIsSet() throws IOException {
        MockEnvironment env = applicationYml().withProperty("NEXUS_LOG_FILE", "../logs/backend.json");

        LogFile logFile = LogFile.get(env);
        assertThat(logFile).isNotNull();
        assertThat(logFile.toString()).isEqualTo("../logs/backend.json");
        // ...and that file is structured ECS JSON, while the console stays plain text.
        assertThat(env.getProperty("logging.structured.format.file")).isEqualTo("ecs");
        assertThat(env.getProperty("logging.structured.format.console")).isNull();
    }

    @Test
    void logFileRetentionIsBounded() throws IOException {
        MockEnvironment env = applicationYml();

        assertThat(env.getProperty("logging.logback.rollingpolicy.max-file-size")).isEqualTo("10MB");
        assertThat(env.getProperty("logging.logback.rollingpolicy.total-size-cap")).isEqualTo("50MB");
    }
}
