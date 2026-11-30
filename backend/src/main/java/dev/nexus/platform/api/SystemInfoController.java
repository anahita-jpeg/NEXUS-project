/*
 * Public, unauthenticated endpoint that reports which Nexus backend is answering.
 *
 * Part of the `platform` module. The frontend calls it on start-up to prove the
 * browser -> Next.js -> Spring Boot path works end to end, and it is the first operation in the
 * generated OpenAPI document.
 *
 * Liveness/readiness belong to Spring Boot Actuator (/actuator/health) instead, because Actuator
 * already aggregates the health of the database, disk space and so on. This endpoint is just for
 * identity and version, and it never reveals configuration, paths or secrets.
 */
package dev.nexus.platform.api;

import dev.nexus.platform.config.NexusProperties;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.Instant;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/system")
@Tag(name = "System", description = "Service identity and version")
public class SystemInfoController {

    private final NexusProperties properties;

    // Constructor injection: Spring passes in the NexusProperties bean. No @Autowired field is
    // needed, the dependency is final, and the class can be built with `new` in a unit test.
    public SystemInfoController(NexusProperties properties) {
        this.properties = properties;
    }

    @GetMapping("/info")
    @Operation(summary = "Return backend name, version and current server time")
    public SystemInfoResponse info() {
        return new SystemInfoResponse(properties.appName(), properties.appVersion(), Instant.now());
    }

    /** Response DTO: a dedicated type, so the API shape never leaks internal classes. */
    public record SystemInfoResponse(String name, String version, Instant serverTime) {
    }
}
