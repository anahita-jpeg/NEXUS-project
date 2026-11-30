/*
 * Roles inside a workspace, ordered from least to most privileged:
 *   VIEWER  read and ask questions
 *   EDITOR  + create/modify projects and documents
 *   OWNER   + rename/delete the workspace
 * atLeast() makes checks such as "EDITOR or higher" a single comparison.
 */
package dev.nexus.workspace.domain;

public enum WorkspaceRole {
    VIEWER,
    EDITOR,
    OWNER;

    public boolean atLeast(WorkspaceRole required) {
        return this.ordinal() >= required.ordinal();
    }
}
