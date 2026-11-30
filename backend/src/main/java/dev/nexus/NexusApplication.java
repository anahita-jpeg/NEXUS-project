/*
 * Entry point of the Nexus backend (modular monolith).
 *
 * @SpringBootApplication turns on component scanning for this package and everything below it.
 * That is why every module (identity, workspace, project, document, processing, knowledge,
 * conversation, platform) lives under dev.nexus: Spring discovers their @Controller/@Service/
 * @Repository classes automatically and wires them together through dependency injection.
 *
 * @ConfigurationPropertiesScan registers every @ConfigurationProperties record in the code base,
 * so typed settings (e.g. NexusProperties) can be injected instead of scattering @Value strings.
 */
package dev.nexus;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class NexusApplication {

    public static void main(String[] args) {
        SpringApplication.run(NexusApplication.class, args);
    }
}
