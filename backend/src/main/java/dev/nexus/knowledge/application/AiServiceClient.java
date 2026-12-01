/*
 * Typed HTTP client for the internal Python AI service (the Java side of the contract in docs/API.md).
 *
 * Every call:
 *   - sends X-Nexus-Service-Token (service-to-service auth) and X-Request-Id (so one request can be traced
 *     across both processes' logs);
 *   - carries the W3C `traceparent` header and records an `http.client.requests` timer, because the RestClient is
 *     built from Spring Boot's auto-configured RestClient.Builder (which has the ObservationRegistry attached).
 *     Paths are passed as URI TEMPLATES ("/v1/vectors/documents/{id}"), so the metric's `uri` label is the template,
 *     never a document id (no high-cardinality labels);
 *   - has connect/read timeouts (a hung AI service must never hang a user request or a worker forever);
 *   - converts failures into AiServiceException(permanent?) according to the status-code contract.
 *
 * JSON is (de)serialized with a dedicated snake_case JsonMapper, so the Python side keeps idiomatic field names
 * (page_count) and the Java side keeps idiomatic ones (pageCount), without annotating every field.
 *
 * The client is only ever called with data the caller has ALREADY authorized (see KnowledgeService and the pipeline).
 */
package dev.nexus.knowledge.application;

import dev.nexus.platform.web.RequestIdFilter;
import java.net.http.HttpClient;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.PropertyNamingStrategies;
import tools.jackson.databind.json.JsonMapper;

@Component
public class AiServiceClient {

    // ---- Contract DTOs (field names become snake_case on the wire) ----
    public record Segment(String text, Integer page, String section) {
    }

    public record Extraction(String fileType, Integer pageCount, int charCount, List<Segment> segments) {
    }

    public record Chunk(int index, String text, Integer page, String section, int segmentIndex, int startOffset,
            int endOffset) {
    }

    public record Chunking(int chunkSize, int chunkOverlap, List<Chunk> chunks) {
    }

    public record Embeddings(String model, int dimensions, List<List<Float>> vectors) {
    }

    public record VectorPoint(UUID chunkId, int chunkIndex, List<Float> vector) {
    }

    public record SearchHit(UUID chunkId, UUID documentId, UUID projectId, UUID workspaceId, double score) {
    }

    public record SearchResult(String model, List<SearchHit> hits) {
    }

    public record AnswerContext(int ref, String source, String text) {
    }

    public record Answer(String answer, List<Integer> citedRefs, boolean grounded, String provider, String model) {
    }

    private final RestClient http;
    private final JsonMapper json;
    private final AiServiceProperties props;

    public AiServiceClient(AiServiceProperties props, RestClient.Builder builder) {
        this.props = props;
        this.json = JsonMapper.builder().propertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE).build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(
                HttpClient.newBuilder().connectTimeout(props.connectTimeout()).build());
        factory.setReadTimeout(props.readTimeout());
        this.http = builder.baseUrl(props.url().toString()).requestFactory(factory)
                .defaultHeader("X-Nexus-Service-Token", props.serviceToken())
                .build();
    }

    public Extraction extract(byte[] content, String fileType, String filename) {
        var parts = new LinkedMultiValueMap<String, Object>();
        parts.add("file", new ByteArrayResource(content) {
            @Override
            public String getFilename() {
                return "upload";   // the real filename is irrelevant to extraction and never leaves the backend
            }
        });
        parts.add("file_type", fileType);
        return exchange(HttpMethod.POST, "/v1/extract", MediaType.MULTIPART_FORM_DATA, parts, Extraction.class);
    }

    public Chunking chunk(List<Segment> segments) {
        return post("/v1/chunk", Map.of("segments", segments, "chunk_size", props.chunkSize(),
                "chunk_overlap", props.chunkOverlap()), Chunking.class);
    }

    public Embeddings embedDocuments(List<String> texts) {
        return post("/v1/embed", Map.of("texts", texts, "kind", "document"), Embeddings.class);
    }

    public void indexDocument(UUID documentId, UUID workspaceId, UUID projectId, List<VectorPoint> points) {
        exchange(HttpMethod.PUT, "/v1/vectors/documents/{documentId}", MediaType.APPLICATION_JSON,
                write(Map.of("workspace_id", workspaceId, "project_id", projectId, "points", points)), JsonNode.class,
                documentId);
    }

    public void deleteVectors(List<UUID> documentIds) {
        post("/v1/vectors/delete", Map.of("document_ids", documentIds), JsonNode.class);
    }

    /** workspaceIds must be the ids the caller is authorized for; the AI service refuses an empty list. */
    public SearchResult search(String query, List<UUID> workspaceIds, List<UUID> projectIds, int limit, double minScore) {
        var body = new java.util.LinkedHashMap<String, Object>();
        body.put("query", query);
        body.put("workspace_ids", workspaceIds);
        if (projectIds != null && !projectIds.isEmpty()) {
            body.put("project_ids", projectIds);
        }
        body.put("limit", limit);
        body.put("score_threshold", minScore);
        return post("/v1/search", body, SearchResult.class);
    }

    public Answer answer(String question, List<AnswerContext> contexts, List<Map<String, String>> history) {
        return post("/v1/answer", Map.of("question", question, "contexts", contexts, "history", history), Answer.class);
    }

    public boolean healthy() {
        try {
            return http.get().uri("/health").retrieve().toBodilessEntity().getStatusCode().is2xxSuccessful();
        } catch (RuntimeException e) {
            return false;
        }
    }

    private <T> T post(String path, Object body, Class<T> type) {
        return exchange(HttpMethod.POST, path, MediaType.APPLICATION_JSON, write(body), type);
    }

    private String write(Object body) {
        return json.writeValueAsString(body);
    }

    private <T> T exchange(HttpMethod method, String path, MediaType contentType, Object body, Class<T> type,
            Object... uriVariables) {
        try {
            return http.method(method).uri(path, uriVariables).contentType(contentType)
                    .header(RequestIdFilter.HEADER, requestId())
                    .accept(MediaType.APPLICATION_JSON)
                    .body(body)
                    .exchange((req, res) -> {
                        String text = new String(res.getBody().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        int status = res.getStatusCode().value();
                        if (status >= 200 && status < 300) {
                            return json.readValue(text, type);
                        }
                        throw failure(method, path, status, text);
                    });
        } catch (ResourceAccessException e) {
            // Connection refused / timeout: the service is down or overloaded → transient.
            throw new AiServiceException("AI service unreachable: " + e.getMostSpecificCause().getClass().getSimpleName(),
                    "UNREACHABLE", false, e);
        }
    }

    private AiServiceException failure(HttpMethod method, String path, int status, String body) {
        String code = "HTTP_" + status;
        String detail = "AI service returned HTTP " + status;
        try {
            JsonNode node = json.readTree(body);
            if (node.hasNonNull("error")) {
                code = node.get("error").asString();
            }
            if (node.hasNonNull("detail") && node.get("detail").isString()) {
                detail = node.get("detail").asString();
            }
        } catch (RuntimeException ignored) {
            // non-JSON error body: keep the generic message
        }
        boolean permanent = status < 500 || status == 502;
        return new AiServiceException(detail, code, permanent, null);
    }

    private static String requestId() {
        String id = MDC.get(RequestIdFilter.MDC_KEY);
        return id != null ? id : UUID.randomUUID().toString();
    }
}
