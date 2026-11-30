/*
 * Gives every HTTP request a correlation id (observability).
 *
 * The id is taken from an incoming `X-Request-Id` header when it is well-formed (e.g. set by a proxy),
 * otherwise generated. It is placed in the SLF4J MDC, so every log line written while handling the request
 * includes it (see logging.pattern.correlation), and it is echoed in the response header and in error bodies.
 * One id therefore ties together a user's bug report, the error JSON they saw and the server logs.
 *
 * The id is also forwarded to the AI service (Phase 8), so that one request can be traced across both processes.
 */
package dev.nexus.platform.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class RequestIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";
    // Only accept short, safe ids from clients; anything else could be used to inject fake log lines.
    private static final Pattern SAFE_ID = Pattern.compile("[A-Za-z0-9-]{8,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HEADER);
        String requestId = incoming != null && SAFE_ID.matcher(incoming).matches() ? incoming : UUID.randomUUID().toString();
        MDC.put(MDC_KEY, requestId);
        response.setHeader(HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            // Threads are reused (or virtual threads re-mounted); always clean up thread-local state.
            MDC.remove(MDC_KEY);
        }
    }
}
