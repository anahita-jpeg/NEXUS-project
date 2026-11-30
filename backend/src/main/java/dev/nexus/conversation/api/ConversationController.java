/*
 * REST API for conversations: create/list per workspace, read (with messages and citations), rename, delete, and
 * POST a question to get a grounded, cited answer.
 */
package dev.nexus.conversation.api;

import dev.nexus.conversation.application.ConversationService;
import dev.nexus.conversation.application.ConversationService.MessageView;
import dev.nexus.conversation.domain.Citation;
import dev.nexus.conversation.domain.Conversation;
import dev.nexus.conversation.domain.Message;
import dev.nexus.platform.security.CurrentUser;
import dev.nexus.platform.web.PageResponse;
import dev.nexus.platform.web.RateLimiter;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
@Tag(name = "Conversations")
public class ConversationController {

    public record CreateRequest(@Size(max = 200) String title, UUID projectId) {
    }

    public record RenameRequest(@NotBlank @Size(max = 200) String title) {
    }

    public record AskRequest(@NotBlank @Size(max = 2000) String content) {
    }

    public record ConversationResponse(UUID id, UUID workspaceId, UUID projectId, String title, Instant createdAt,
            Instant updatedAt) {
        static ConversationResponse from(Conversation c) {
            return new ConversationResponse(c.getId(), c.getWorkspaceId(), c.getProjectId(), c.getTitle(), c.getCreatedAt(),
                    c.getUpdatedAt());
        }
    }

    public record CitationResponse(int ref, UUID chunkId, UUID documentId, String documentName, Integer page,
            String section, String snippet, double score) {
        static CitationResponse from(Citation c) {
            return new CitationResponse(c.getRef(), c.getChunkId(), c.getDocumentId(), c.getDocumentName(),
                    c.getPageNumber(), c.getSection(), c.getSnippet(), Math.round(c.getScore() * 1000) / 1000.0);
        }
    }

    public record MessageResponse(UUID id, Message.Role role, String content, Boolean grounded, String provider,
            String model, Instant createdAt, List<CitationResponse> citations) {
        static MessageResponse from(MessageView v) {
            Message m = v.message();
            return new MessageResponse(m.getId(), m.getRole(), m.getContent(), m.getGrounded(), m.getProvider(),
                    m.getModel(), m.getCreatedAt(), v.citations().stream().map(CitationResponse::from).toList());
        }
    }

    public record ConversationDetail(ConversationResponse conversation, List<MessageResponse> messages) {
    }

    public record ExchangeResponse(MessageResponse question, MessageResponse answer) {
    }

    private final ConversationService service;
    private final RateLimiter rateLimiter;

    public ConversationController(ConversationService service, RateLimiter rateLimiter) {
        this.service = service;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/workspaces/{workspaceId}/conversations")
    @Operation(summary = "Start a conversation, optionally scoped to one project")
    public ResponseEntity<ConversationResponse> create(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId,
            @Valid @RequestBody CreateRequest req) {
        var c = ConversationResponse.from(service.create(CurrentUser.id(jwt), workspaceId, req.title(), req.projectId()));
        return ResponseEntity.created(URI.create("/api/v1/conversations/" + c.id())).body(c);
    }

    @GetMapping("/workspaces/{workspaceId}/conversations")
    @Operation(summary = "The caller's conversations in a workspace, most recently active first")
    public PageResponse<ConversationResponse> list(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID workspaceId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return PageResponse.of(service.list(CurrentUser.id(jwt), workspaceId, page, size), ConversationResponse::from);
    }

    @GetMapping("/conversations/{conversationId}")
    public ConversationDetail get(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID conversationId) {
        var view = service.get(CurrentUser.id(jwt), conversationId);
        return new ConversationDetail(ConversationResponse.from(view.conversation()),
                view.messages().stream().map(MessageResponse::from).toList());
    }

    @PatchMapping("/conversations/{conversationId}")
    public ConversationResponse rename(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID conversationId,
            @Valid @RequestBody RenameRequest req) {
        return ConversationResponse.from(service.rename(CurrentUser.id(jwt), conversationId, req.title()));
    }

    @DeleteMapping("/conversations/{conversationId}")
    public ResponseEntity<Void> delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID conversationId) {
        service.delete(CurrentUser.id(jwt), conversationId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/conversations/{conversationId}/messages")
    @Operation(summary = "Ask a question; returns the stored question and the grounded, cited answer")
    public ResponseEntity<ExchangeResponse> ask(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID conversationId,
            @Valid @RequestBody AskRequest req) {
        rateLimiter.check(CurrentUser.id(jwt), RateLimiter.Action.ASK);
        var ex = service.ask(CurrentUser.id(jwt), conversationId, req.content());
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new ExchangeResponse(MessageResponse.from(ex.question()), MessageResponse.from(ex.answer())));
    }
}
