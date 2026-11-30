/*
 * How the pipeline reports failures to the engine. The type decides what happens next:
 *
 *   Permanent : retrying cannot help (corrupt/encrypted file, no extractable text, unsupported content).
 *               → job FAILED immediately; the user sees the reason and can still retry manually.
 *   anything else (Transient or unexpected exceptions): the problem may go away (AI service restarting, network
 *               timeout, provider rate limit). → retry with backoff until maxAttempts.
 *
 * Unknown exceptions are treated as transient on purpose: wrongly retrying a hopeless job costs a little CPU,
 * while wrongly giving up on a recoverable one loses the user's document.
 */
package dev.nexus.processing.application;

public class ProcessingFailure extends RuntimeException {

    private final boolean permanent;

    private ProcessingFailure(String message, boolean permanent, Throwable cause) {
        super(message, cause);
        this.permanent = permanent;
    }

    public static ProcessingFailure permanent(String userFacingReason) {
        return new ProcessingFailure(userFacingReason, true, null);
    }

    public static ProcessingFailure transientFailure(String reason, Throwable cause) {
        return new ProcessingFailure(reason, false, cause);
    }

    public boolean isPermanent() {
        return permanent;
    }
}
