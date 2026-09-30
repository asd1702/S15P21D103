-- Index for the cursor-paged chat list:
--   WHERE user_id = ? AND is_deleted = false AND chat_id < ? ORDER BY chat_id DESC LIMIT ?
--
-- With only idx_chats_user, PostgreSQL picked a backward scan of chats_pkey and
-- filtered rows until it found a page. Once other users' newer chats piled up,
-- that scan read almost the whole table per request (12,631 rows removed by the
-- filter for one 21-row page, 4.6 ms), and the chat list saturated the
-- PostgreSQL CPU limit at about 115 requests/s. This index returns a page
-- directly, so the cost no longer grows with other users' data.

CREATE INDEX idx_chats_user_active_id
    ON chats (user_id, chat_id DESC)
    WHERE is_deleted = false;
