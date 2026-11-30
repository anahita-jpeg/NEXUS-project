/*
 * A failed call to the AI service, classified by the error contract (docs/API.md):
 *   permanent = true  → 4xx/422/502: the input or configuration is wrong; retrying the same call will not help
 *   permanent = false → 503/5xx, timeout, connection refused: the service or a dependency is temporarily down
 * `code` is the AI service's machine-readable error (e.g. NO_TEXT, UNREADABLE, LLM_UNAVAILABLE).
 */
package dev.nexus.knowledge.application;

public class AiServiceException extends RuntimeException {

    private final boolean permanent;
    private final String code;

    public AiServiceException(String message, String code, boolean permanent, Throwable cause) {
        super(message, cause);
        this.code = code;
        this.permanent = permanent;
    }

    public boolean isPermanent() {
        return permanent;
    }

    public String code() {
        return code;
    }
}
