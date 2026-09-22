-- 접수된 주문이 실제로 얼마나 체결됐는지 기록한다.
-- status 는 "증권사에 주문을 보냈는가"이고, fill_status 는 "보낸 주문이 얼마나 사고팔렸는가"다.
ALTER TABLE order_executions
    ADD COLUMN fill_status VARCHAR(16),
    ADD COLUMN filled_qty INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN avg_fill_price BIGINT,
    ADD COLUMN fill_checked_at TIMESTAMP;

ALTER TABLE order_executions
    ADD CONSTRAINT ck_order_executions_fill_status
        CHECK (fill_status IS NULL OR fill_status IN ('PENDING', 'PARTIAL', 'FILLED', 'CANCELED'));
