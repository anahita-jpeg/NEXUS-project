/*
 * Conversations and the RAG question-answering flow.
 *
 * ask() request trace:
 *   1. authorize   : conversation must belong to the caller AND the caller must still be a workspace member
 *   2. retrieve    : KnowledgeService.retrieve → Qdrant filtered by this workspace (and the conversation's project),
 *                    every hit re-loaded and re-authorized from PostgreSQL (unauthorized text cannot reach the prompt)
 *   3. generate    : AI service /v1/answer with numbered passages [1..n] and recent history
 *                    (it declines with grounded=false when the passages do not answer the question)
 *   4. validate    : citations kept only if the ref is one of the passages we supplied (checked again here in Java)
 *   5. persist     : ONE short transaction saves the user message, the assistant message and the citation
 *                    snapshots. If generation failed, nothing is saved, and the client gets 503/502 and can retry.
 *
 * Steps 2-3 are network calls and run OUTSIDE any database transaction.
 */
package dev.nexus.conversation.application;

import dev.nexus.conversation.domain.Citation;
import dev.nexus.conversation.domain.Conversation;
import dev.nexus.conversation.domain.Message;
import dev.nexus.conversation.persistence.CitationRepository;
import dev.nexus.conversation.persistence.ConversationRepository;
import dev.nexus.conversation.persistence.MessageRepository;
import dev.nexus.knowledge.application.AiServiceClient;
import dev.nexus.knowledge.application.AiServiceException;
import dev.nexus.knowledge.application.AiServiceProperties;
import dev.nexus.knowledge.application.KnowledgeService;
import dev.nexus.knowledge.application.KnowledgeService.Passage;
import dev.nexus.platform.web.ApiException;
import dev.nexus.workspace.application.WorkspaceAccess;
import dev.nexus.workspace.domain.WorkspaceRole;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ConversationService {

    private static final Logger log = LoggerFactory.getLogger(ConversationService.class);

    /** A message with its citations, as returned to the API layer. */
    public record MessageView(Message message, List<Citation> citations) {
    }

    public record ConversationView(Conversation conversation, List<MessageView> messages) {
    }

    public record Exchange(MessageView question, MessageView answer) {
    }

    private final ConversationRepository conversations;
    private final MessageRepository messages;
    private final CitationRepository citations;
    private final WorkspaceAccess access;
    private final KnowledgeService knowledge;
    private final AiServiceClient ai;
    private final AiServiceProperties props;
    private final TransactionTemplate tx;
    private final Clock clock;

    public ConversationService(ConversationRepository conversations, MessageRepository messages, CitationRepository citations,
            WorkspaceAccess access, KnowledgeService knowledge, AiServiceClient ai, AiServiceProperties props,
            TransactionTemplate tx, Clock clock) {
        this.conversations = conversations;
        this.messages = messages;
        this.citations = citations;
        this.access = access;
        this.knowledge = knowledge;
        this.ai = ai;
        this.props = props;
        this.tx = tx;
        this.clock = clock;
    }

    @Transactional
    public Conversation create(UUID userId, UUID workspaceId, String title, UUID projectId) {
        access.require(workspaceId, userId, WorkspaceRole.VIEWER);
        if (projectId != null) {
            knowledge.verifiedProjects(workspaceId, List.of(projectId));   // 404 unless it is in this workspace
        }
        String cleanTitle = title == null || title.isBlank() ? null : title.strip();
        return conversations.save(new Conversation(workspaceId, userId, projectId, cleanTitle, clock.instant()));
    }

    @Transactional(readOnly = true)
    public Page<Conversation> list(UUID userId, UUID workspaceId, int page, int size) {
        access.require(workspaceId, userId, WorkspaceRole.VIEWER);
        return conversations.findByUserIdAndWorkspaceIdOrderByUpdatedAtDesc(userId, workspaceId, PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public ConversationView get(UUID userId, UUID conversationId) {
        Conversation c = requireOwned(userId, conversationId);
        List<Message> all = messages.findByConversationIdOrderByCreatedAtAsc(c.getId());
        Map<UUID, List<Citation>> byMessage = citations.findByMessageIdInOrderByRefAsc(all.stream().map(Message::getId).toList())
                .stream().collect(Collectors.groupingBy(Citation::getMessageId));
        return new ConversationView(c, all.stream()
                .map(m -> new MessageView(m, byMessage.getOrDefault(m.getId(), List.of()))).toList());
    }

    @Transactional
    public Conversation rename(UUID userId, UUID conversationId, String title) {
        Conversation c = requireOwned(userId, conversationId);
        c.rename(title.strip(), clock.instant());
        return c;
    }

    @Transactional
    public void delete(UUID userId, UUID conversationId) {
        conversations.delete(requireOwned(userId, conversationId));
    }

    public Exchange ask(UUID userId, UUID conversationId, String question) {
        Conversation conv = tx.execute(s -> requireOwned(userId, conversationId));
        String q = question.strip();

        List<Map<String, String>> history = recentHistory(conv.getId());
        List<UUID> scope = conv.getProjectId() == null ? List.of() : List.of(conv.getProjectId());
        List<Passage> passages = knowledge.retrieve(conv.getWorkspaceId(), q, scope, props.ragTopK(), props.ragMinScore());

        List<AiServiceClient.AnswerContext> contexts = new ArrayList<>();
        for (int i = 0; i < passages.size(); i++) {
            contexts.add(new AiServiceClient.AnswerContext(i + 1, passages.get(i).sourceLabel(), passages.get(i).text()));
        }
        AiServiceClient.Answer answer;
        try {
            answer = ai.answer(q, contexts, history);
        } catch (AiServiceException e) {
            log.warn("Answer generation failed ({}): {}", e.code(), e.getMessage());
            throw e.isPermanent()
                    ? new ApiException(HttpStatus.BAD_GATEWAY, "Bad Gateway", "The answer service rejected the request: " + e.getMessage())
                    : new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Service Unavailable",
                            "The answer service is temporarily unavailable. Please try again.");
        }

        // Defence in depth: the AI service already validated refs; drop anything outside 1..n again.
        List<Integer> refs = answer.citedRefs() == null ? List.of()
                : answer.citedRefs().stream().filter(r -> r >= 1 && r <= passages.size()).distinct().toList();
        boolean grounded = answer.grounded() && !refs.isEmpty();

        return tx.execute(s -> {
            Conversation c = requireOwned(userId, conversationId);   // still ours? (could have been deleted meanwhile)
            var now = clock.instant();
            Message userMsg = messages.save(Message.user(c.getId(), q, now));
            Message botMsg = messages.save(Message.assistant(c.getId(), answer.answer(), grounded, answer.provider(),
                    answer.model(), now.plusMillis(1)));
            List<Citation> saved = new ArrayList<>();
            for (int ref : refs) {
                Passage p = passages.get(ref - 1);
                saved.add(new Citation(botMsg.getId(), ref, p.chunkId(), p.documentId(), p.filename(), p.page(),
                        p.section(), p.text(), p.score()));
            }
            citations.saveAll(saved);
            c.recordActivity(q, now);
            return new Exchange(new MessageView(userMsg, List.of()), new MessageView(botMsg, saved));
        });
    }

    /** The last few turns, oldest first, so follow-up questions ("and in 2024?") have context. */
    private List<Map<String, String>> recentHistory(UUID conversationId) {
        List<Message> recent = new ArrayList<>(tx.execute(s -> messages.findTop10ByConversationIdOrderByCreatedAtDesc(conversationId)));
        Collections.reverse(recent);
        return recent.stream()
                .map(m -> Map.of("role", m.getRole() == Message.Role.USER ? "user" : "assistant", "content", m.getContent()))
                .toList();
    }

    /** 404 unless the conversation exists, belongs to the caller, and the caller is still a workspace member. */
    private Conversation requireOwned(UUID userId, UUID conversationId) {
        Conversation c = conversations.findById(conversationId).orElseThrow(() -> ApiException.notFound("Conversation"));
        if (!c.getUserId().equals(userId)) {
            throw ApiException.notFound("Conversation");
        }
        access.require(c.getWorkspaceId(), userId, WorkspaceRole.VIEWER);
        return c;
    }
}
