-- =====================================================================
-- 주식 챗봇 서비스 스키마 (PostgreSQL)
-- 전제:
--   - created_at / updated_at 은 JPA Auditing 이 채운다 (DB 트리거/DEFAULT 없음)
--   - JPA 연관관계 매핑은 하지 않음 (엔티티는 FK ID 를 일반 컬럼으로 보유)
--   - 단, 데이터 정합성을 위해 DB 레벨 FOREIGN KEY 제약은 유지
-- 생성 순서: 부모 테이블 → 자식 테이블
-- =====================================================================

-- ---------------------------------------------------------------------
-- 사용자
-- ---------------------------------------------------------------------
CREATE TABLE users (
                       user_id          BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                       provider         VARCHAR(20)  NOT NULL,
                       provider_user_id VARCHAR(255) NOT NULL,
                       user_email       VARCHAR(255),                 -- 카카오 대비 nullable
                       user_name        VARCHAR(50)  NOT NULL,
                       profile_img      VARCHAR(500),                 -- 구글 URL 꽤 길어서 500
                       role             VARCHAR(10)  NOT NULL DEFAULT 'USER',
                       created_at       TIMESTAMP    NOT NULL ,
                       updated_at       TIMESTAMP    NOT NULL ,
                       is_deleted       BOOLEAN      NOT NULL DEFAULT FALSE,
                       CONSTRAINT uk_users_provider UNIQUE (provider, provider_user_id),
                       CONSTRAINT ck_users_role CHECK (role IN ('USER', 'ADMIN'))
);

-- 탈퇴 안 한 유저끼리만 이메일 유니크
CREATE UNIQUE INDEX uk_users_email_active
    ON users (user_email) WHERE is_deleted = FALSE AND user_email IS NOT NULL;

-- ---------------------------------------------------------------------
-- 증권사
-- ---------------------------------------------------------------------
CREATE TABLE ibs (
                     ib_id   INTEGER     GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                     ib_name VARCHAR(20) NOT NULL,
                     ib_name VARCHAR(20) NOT NULL,
                     CONSTRAINT uk_ibs_code UNIQUE (ib_code)
);

-- ---------------------------------------------------------------------
-- 토큰 리프레쉬
-- ---------------------------------------------------------------------
CREATE TABLE refresh_tokens (
                                refresh_token_id BIGINT       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                                user_id          BIGINT       NOT NULL,
                                token_hash       VARCHAR(255) NOT NULL,
                                expires_at       TIMESTAMP    NOT NULL,
                                created_at       TIMESTAMP    NOT NULL,
                                revoked_at       TIMESTAMP    NULL,
                                CONSTRAINT uk_refresh_token_hash UNIQUE (token_hash),
                                CONSTRAINT fk_refresh_user FOREIGN KEY (user_id) REFERENCES users (user_id)
                                    ON DELETE CASCADE ON UPDATE CASCADE
);
CREATE INDEX idx_refresh_user ON refresh_tokens (user_id);

-- ---------------------------------------------------------------------
-- 증권사 API (계정별 API 키) — 키는 앱단에서 AES-256-GCM 암호화 후 저장
-- ---------------------------------------------------------------------
CREATE TABLE accounts (
                          account_id     INTEGER     GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                          user_id        BIGINT      NOT NULL,
                          ib_id          INTEGER     NOT NULL,
                          account_number VARCHAR(50) NOT NULL,
                          app_key        BYTEA       NOT NULL,
                          secret_key     BYTEA       NOT NULL,
                          key_iv         BYTEA       NOT NULL,
                          created_at     TIMESTAMP   NOT NULL,
                          updated_at     TIMESTAMP   NOT NULL,
                          CONSTRAINT uk_accounts_user_ib_number UNIQUE (user_id, ib_id, account_number),
                          CONSTRAINT fk_accounts_user FOREIGN KEY (user_id) REFERENCES users (user_id)
                              ON DELETE CASCADE ON UPDATE CASCADE,
                          CONSTRAINT fk_accounts_ib FOREIGN KEY (ib_id) REFERENCES ibs (ib_id)
                              ON DELETE RESTRICT ON UPDATE CASCADE
);
CREATE INDEX idx_accounts_user ON accounts (user_id);
CREATE INDEX idx_accounts_ib   ON accounts (ib_id);

-- ---------------------------------------------------------------------
-- 채팅
-- ---------------------------------------------------------------------
CREATE TABLE chats (
                       chat_id    BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                       user_id    BIGINT      NOT NULL,
                       chat_title VARCHAR(50) NOT NULL,
                       created_at TIMESTAMP   NOT NULL,
                       updated_at TIMESTAMP   NOT NULL,
                       is_deleted BOOLEAN     NOT NULL DEFAULT FALSE,
                       CONSTRAINT fk_chats_user FOREIGN KEY (user_id) REFERENCES users (user_id)
                           ON DELETE CASCADE ON UPDATE CASCADE
);
CREATE INDEX idx_chats_user ON chats (user_id);

-- ---------------------------------------------------------------------
-- 채팅 메세지
-- ---------------------------------------------------------------------
CREATE TABLE messages (
                          message_id  BIGINT      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
                          chat_id     BIGINT      NOT NULL,
                          ask_message TEXT        NOT NULL,
                          ans_message TEXT        NOT NULL,
                          created_at  TIMESTAMP   NOT NULL,
                          updated_at  TIMESTAMP   NOT NULL,
                          CONSTRAINT fk_messages_chat FOREIGN KEY (chat_id) REFERENCES chats (chat_id)
                              ON DELETE CASCADE ON UPDATE CASCADE
);

CREATE INDEX idx_messages_chat ON messages (chat_id);

COMMENT ON TABLE  messages             IS '채팅 메세지';
COMMENT ON COLUMN messages.message_id  IS '메세지 ID';
COMMENT ON COLUMN messages.chat_id     IS '채팅 ID';
COMMENT ON COLUMN messages.ask_message IS '질문 내용';
COMMENT ON COLUMN messages.ans_message IS '답변 내용';

INSERT INTO ibs (ib_name)
SELECT v.name FROM (VALUES ('한국투자증권'), ('키움증권')) AS v(name)
WHERE NOT EXISTS (SELECT 1 FROM ibs WHERE ib_name = v.name);