/*
 * Turns on Spring's @Scheduled support, used by ProcessingWorker.poll(). It runs on a single scheduler thread;
 * actual job work happens on the worker's own bounded pool, so a slow job never delays polling.
 */
package dev.nexus.platform.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
public class SchedulingConfig {
}
