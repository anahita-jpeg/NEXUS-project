/*
 * Removes data that lives OUTSIDE PostgreSQL (stored files, and vectors via DocumentsPurged) when documents are
 * deleted, directly or through a project/workspace deletion.
 *
 * Why after commit: if we deleted files first and the database transaction then rolled back, the rows would point at
 * missing files. Deleting after a successful commit can, in the worst case (crash in between), leave an orphan file.
 * That is harmless and preferable to a dangling reference.
 *
 * Workspace/project deletions cascade in SQL, so the listeners below collect the affected keys/ids BEFORE the rows
 * disappear. They run inside the deleting transaction, because the events are published there.
 */
package dev.nexus.document.application;

import dev.nexus.document.application.DocumentEvents.DocumentsPurged;
import dev.nexus.document.persistence.DocumentRepository;
import dev.nexus.project.application.ProjectService.ProjectDeletionRequested;
import dev.nexus.workspace.application.WorkspaceService.WorkspaceDeletionRequested;
import java.util.List;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Component
public class DocumentCleanup {

    private final DocumentRepository documents;
    private final StorageService storage;
    private final ApplicationEventPublisher events;

    public DocumentCleanup(DocumentRepository documents, StorageService storage, ApplicationEventPublisher events) {
        this.documents = documents;
        this.storage = storage;
        this.events = events;
    }

    @EventListener
    void onWorkspaceDeletion(WorkspaceDeletionRequested event) {
        afterCommit(documents.findIdsByWorkspace(event.workspaceId()), documents.findStorageKeysByWorkspace(event.workspaceId()));
    }

    @EventListener
    void onProjectDeletion(ProjectDeletionRequested event) {
        afterCommit(documents.findIdsByProject(event.projectId()), documents.findStorageKeysByProject(event.projectId()));
    }

    /** Must be called inside an active transaction. */
    public void afterCommit(List<UUID> documentIds, List<String> storageKeys) {
        if (documentIds.isEmpty() && storageKeys.isEmpty()) {
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                storageKeys.forEach(storage::delete);
                events.publishEvent(new DocumentsPurged(List.copyOf(documentIds)));
            }
        });
    }
}
