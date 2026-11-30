-- V6: conversations, messages and citations (RAG question answering).

CREATE TABLE conversations (
    id            uuid          PRIMARY KEY,
    workspace_id  uuid          NOT NULL REFERENCES workspaces (id) ON DELETE CASCADE,
    user_id       uuid          NOT NULL REFERENCES users (id) ON DELETE CASCADE,   -- conversations are private
    project_id    uuid          REFERENCES projects (id) ON DELETE SET NULL,        -- optional retrieval scope
    title         varchar(200),
    created_at    timestamptz   NOT NULL DEFAULT now(),
    updated_at    timestamptz   NOT NULL DEFAULT now()
);
-- Serves "my conversations in this workspace, most recent first".
CREATE INDEX ix_conversations_owner ON conversations (user_id, workspace_id, updated_at DESC);

CREATE TABLE messages (
    id               uuid          PRIMARY KEY,
    conversation_id  uuid          NOT NULL REFERENCES conversations (id) ON DELETE CASCADE,
    role             varchar(16)   NOT NULL CHECK (role IN ('USER', 'ASSISTANT')),
    content          text          NOT NULL,
    grounded         boolean,                       -- assistant only: did the answer cite real evidence?
    provider         varchar(50),                   -- assistant only: "extractive" / "anthropic"
    model            varchar(100),
    created_at       timestamptz   NOT NULL DEFAULT now()
);
CREATE INDEX ix_messages_conversation ON messages (conversation_id, created_at);

-- A citation is a SNAPSHOT of the passage the answer relied on, so history stays readable after the document is
-- deleted. chunk_id has no FK on purpose: chunk ids are deterministic, so they survive re-indexing (delete +
-- re-insert), and a missing chunk just means "source no longer available".
CREATE TABLE citations (
    id             uuid           PRIMARY KEY,
    message_id     uuid           NOT NULL REFERENCES messages (id) ON DELETE CASCADE,
    ref            integer        NOT NULL,         -- the [n] used in the answer text
    chunk_id       uuid,
    document_id    uuid           REFERENCES documents (id) ON DELETE SET NULL,
    document_name  varchar(255)   NOT NULL,
    page_number    integer,
    section        varchar(200),
    snippet        text           NOT NULL,
    score          double precision NOT NULL,
    UNIQUE (message_id, ref)
);
CREATE INDEX ix_citations_message ON citations (message_id);
