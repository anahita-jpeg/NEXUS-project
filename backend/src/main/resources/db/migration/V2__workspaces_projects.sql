-- V2: workspaces, memberships and projects.
--
-- Membership is modelled as its own table from day one, even though only owners exist today. Sharing a workspace
-- later then means inserting a row with role EDITOR/VIEWER, not a schema redesign. Every authorization check
-- goes through workspace_members.

CREATE TABLE workspaces (
    id          uuid         PRIMARY KEY,
    name        varchar(100) NOT NULL,
    description varchar(1000),
    created_by  uuid         NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    created_at  timestamptz  NOT NULL DEFAULT now(),
    updated_at  timestamptz  NOT NULL DEFAULT now()
);

CREATE TABLE workspace_members (
    workspace_id uuid        NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    user_id      uuid        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    role         varchar(16) NOT NULL CHECK (role IN ('OWNER', 'EDITOR', 'VIEWER')),
    created_at   timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (workspace_id, user_id)
);
-- The PK index serves "members of workspace X". This one serves the hot path "workspaces of user Y".
CREATE INDEX ix_workspace_members_user ON workspace_members (user_id);

CREATE TABLE projects (
    id           uuid         PRIMARY KEY,
    workspace_id uuid         NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    name         varchar(100) NOT NULL,
    description  varchar(1000),
    created_at   timestamptz  NOT NULL DEFAULT now(),
    updated_at   timestamptz  NOT NULL DEFAULT now()
);
-- Project names are unique within a workspace (case-insensitive). The index also serves listing by workspace.
CREATE UNIQUE INDEX ux_projects_workspace_name ON projects (workspace_id, lower(name));
CREATE INDEX ix_projects_workspace_created ON projects (workspace_id, created_at DESC);
