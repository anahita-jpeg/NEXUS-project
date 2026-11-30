/*
 * Base class for errors that the application raises on purpose and that map to a specific HTTP status.
 *
 * Part of `platform.web`. Services throw these (e.g. NotFoundException) without knowing anything about
 * HTTP responses; GlobalExceptionHandler turns them into RFC 9457 problem+json. This keeps business code
 * free of ResponseEntity plumbing, and gives every error the same response shape.
 *
 * The message is shown to API clients, so it must never contain internal details (SQL, file paths, stack traces).
 */
package dev.nexus.platform.web;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String title;
    /** Extra machine-readable fields for the problem body (e.g. the id of an existing duplicate). */
    private final java.util.Map<String, Object> properties = new java.util.LinkedHashMap<>();

    public ApiException(HttpStatus status, String title, String detail) {
        super(detail);
        this.status = status;
        this.title = title;
    }

    public ApiException with(String key, Object value) {
        properties.put(key, value);
        return this;
    }

    public java.util.Map<String, Object> properties() {
        return properties;
    }

    public HttpStatus status() {
        return status;
    }

    public String title() {
        return title;
    }

    /** 404. Also used for "exists but is not yours", so attackers cannot probe for other users' ids. */
    public static ApiException notFound(String what) {
        return new ApiException(HttpStatus.NOT_FOUND, "Not Found", what + " not found");
    }

    public static ApiException conflict(String detail) {
        return new ApiException(HttpStatus.CONFLICT, "Conflict", detail);
    }

    public static ApiException badRequest(String detail) {
        return new ApiException(HttpStatus.BAD_REQUEST, "Bad Request", detail);
    }

    public static ApiException forbidden(String detail) {
        return new ApiException(HttpStatus.FORBIDDEN, "Forbidden", detail);
    }

    public static ApiException unauthorized(String detail) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "Unauthorized", detail);
    }
}
