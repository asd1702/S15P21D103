-- Client-generated request id for idempotent chat creation.
--
-- The client sends one UUID per user action and reuses it on every retry. A
-- retry that reaches the server after the first attempt already committed (for
-- example a client timeout during a database failover) returns the existing chat
-- instead of creating a duplicate. The id lives on the chat row itself, so it is
-- committed or rolled back together with the chat and needs no expiry.
--
-- User messages reuse the existing messages.business_key unique index
-- ('USER:<userId>:<clientMessageId>') and need no schema change.

ALTER TABLE chats
    ADD COLUMN client_request_id UUID;

CREATE UNIQUE INDEX uk_chats_user_client_request
    ON chats (user_id, client_request_id)
    WHERE client_request_id IS NOT NULL;
