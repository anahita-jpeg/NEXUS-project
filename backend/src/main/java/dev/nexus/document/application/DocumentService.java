/*
 * Document use cases: secure upload, listing, metadata, download and deletion.
 *
 * Upload flow (each step can reject; nothing is persisted unless all pass):
 *   1. authorize: caller must be EDITOR+ in the project's workspace (404 if the project is not theirs)
 *   2. filename  : strip any path, control characters; keep only for display
 *   3. extension : must be pdf/docx/txt/md/markdown                         → 415 otherwise
 *   4. copy      : stream to a temp file, counting bytes and hashing SHA-256 → 400 if empty, 413 if too large
 *   5. sniff     : bytes must really be that type                           → 415 otherwise
 *   6. persist   : one short DB transaction: duplicate check (409), insert row, move file into place, and publish
 *                  DocumentUploaded (the processing module enqueues the job in this same transaction)
 *
 * The streaming/hashing happens OUTSIDE the DB transaction (TransactionTemplate wraps only step 6), so a slow upload
 * never holds a database connection.
 */
package dev.nexus.document.application;

import dev.nexus.document.application.DocumentEvents.DocumentUploaded;
import dev.nexus.document.domain.Document;
import dev.nexus.document.domain.FileType;
import dev.nexus.document.persistence.DocumentRepository;
import dev.nexus.platform.web.ApiException;
import dev.nexus.project.application.ProjectService;
import dev.nexus.project.domain.Project;
import dev.nexus.workspace.domain.WorkspaceRole;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

@Service
public class DocumentService {

    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    private final DocumentRepository documents;
    private final ProjectService projects;
    private final StorageService storage;
    private final DocumentProperties props;
    private final DocumentCleanup cleanup;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;

    public DocumentService(DocumentRepository documents, ProjectService projects, StorageService storage,
            DocumentProperties props, DocumentCleanup cleanup, ApplicationEventPublisher events, TransactionTemplate tx) {
        this.documents = documents;
        this.projects = projects;
        this.storage = storage;
        this.props = props;
        this.cleanup = cleanup;
        this.events = events;
        this.tx = tx;
    }

    public Document upload(UUID userId, UUID projectId, MultipartFile file) {
        Project project = projects.requireProject(userId, projectId, WorkspaceRole.EDITOR);
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("File is empty");
        }
        String filename = sanitizeFilename(file.getOriginalFilename());
        FileType type = FileType.fromFilename(filename).orElseThrow(() -> new ApiException(
                HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type", "Only PDF, DOCX, TXT and Markdown files are supported"));

        Path temp = null;
        try {
            temp = storage.newTempFile();
            CopyResult copy = copyAndHash(file, temp);
            if (copy.size() == 0) {
                throw ApiException.badRequest("File is empty");
            }
            if (!FileSniffer.matches(temp, type)) {
                throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported Media Type",
                        "File content does not match a valid " + type + " file");
            }
            Path ready = temp;
            Document saved = tx.execute(status -> persist(userId, project, filename, type, copy, ready));
            temp = null;   // ownership moved to storage
            log.info("Stored document {} ({} bytes, {}) in project {}", saved.getId(), copy.size(), type, projectId);
            return saved;
        } catch (IOException e) {
            throw new IllegalStateException("Could not store upload", e);
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                    // the temp directory is inside storage; a leftover .part file is harmless
                }
            }
        }
    }

    private Document persist(UUID userId, Project project, String filename, FileType type, CopyResult copy, Path temp) {
        documents.findByProjectIdAndSha256(project.getId(), copy.sha256()).ifPresent(existing -> {
            throw ApiException.conflict("This file is already in the project").with("existingDocumentId", existing.getId());
        });
        UUID id = UUID.randomUUID();
        String key = project.getWorkspaceId() + "/" + id;
        Document doc = documents.save(new Document(id, project.getWorkspaceId(), project.getId(), userId, filename, key,
                type, copy.size(), copy.sha256()));
        documents.flush();   // surfaces a concurrent-duplicate constraint violation before the file is moved
        try {
            storage.storeFrom(temp, key);
        } catch (IOException e) {
            throw new IllegalStateException("Could not move upload into storage", e);
        }
        // If anything later in this transaction fails, the row is rolled back, so remove the file as well.
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    storage.delete(key);
                }
            }
        });
        events.publishEvent(new DocumentUploaded(doc.getId()));
        return doc;
    }

    @Transactional(readOnly = true)
    public Page<Document> list(UUID userId, UUID projectId, int page, int size) {
        projects.requireProject(userId, projectId, WorkspaceRole.VIEWER);
        return documents.findByProjectIdOrderByCreatedAtDesc(projectId, PageRequest.of(page, size));
    }

    @Transactional(readOnly = true)
    public Document get(UUID userId, UUID documentId) {
        return requireDocument(userId, documentId, WorkspaceRole.VIEWER);
    }

    public InputStream openContent(Document doc) throws IOException {
        return storage.open(doc.getStorageKey());
    }

    @Transactional
    public void delete(UUID userId, UUID documentId) {
        Document doc = requireDocument(userId, documentId, WorkspaceRole.EDITOR);
        documents.delete(doc);
        cleanup.scheduleCleanup(List.of(doc.getId()), List.of(doc.getStorageKey()));
    }

    /** Loads a document and checks workspace access; 404 when missing or not accessible. */
    @Transactional(readOnly = true)
    public Document requireDocument(UUID userId, UUID documentId, WorkspaceRole minimum) {
        Document doc = documents.findById(documentId).orElseThrow(() -> ApiException.notFound("Document"));
        projects.requireProject(userId, doc.getProjectId(), minimum);
        return doc;
    }

    private CopyResult copyAndHash(MultipartFile file, Path temp) throws IOException {
        long max = props.maxFileSize().toBytes();
        MessageDigest sha = sha256();
        long total = 0;
        try (InputStream in = file.getInputStream();
                OutputStream out = new DigestOutputStream(Files.newOutputStream(temp), sha)) {
            byte[] buffer = new byte[64 * 1024];
            int n;
            while ((n = in.read(buffer)) != -1) {
                total += n;
                if (total > max) {
                    throw new ApiException(HttpStatus.CONTENT_TOO_LARGE, "Content Too Large",
                            "File exceeds the maximum size of " + props.maxFileSize().toMegabytes() + " MB");
                }
                out.write(buffer, 0, n);
            }
        }
        return new CopyResult(total, HexFormat.of().formatHex(sha.digest()));
    }

    /**
     * Turns an untrusted client filename into a safe display name: keeps only the last path segment (both / and \,
     * so "..\..\evil.txt" becomes "evil.txt"), removes control characters, and limits the length.
     */
    static String sanitizeFilename(String original) {
        String name = original == null ? "" : original;
        name = name.substring(Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\')) + 1);
        name = name.replaceAll("[\\p{Cntrl}]", "").strip();
        if (name.isEmpty() || name.equals(".") || name.equals("..")) {
            throw ApiException.badRequest("A file name is required");
        }
        return name.length() > 255 ? name.substring(name.length() - 255) : name;
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private record CopyResult(long size, String sha256) {
    }
}
