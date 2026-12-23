-- A hosted-checkout order at the demo payment gateway: created when the customer presses Pay,
-- settled when they finish (or abandon) the gateway page.
CREATE TABLE gateway_order (
    id VARCHAR(40) PRIMARY KEY,
    user_id BIGINT NOT NULL REFERENCES app_user(id) ON DELETE CASCADE,
    session_id BIGINT NOT NULL,
    reservation_ids VARCHAR(500) NOT NULL,
    payment_ids VARCHAR(500) NOT NULL,
    amount NUMERIC(10, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL DEFAULT 'USD',
    status VARCHAR(20) NOT NULL CHECK (status IN ('CREATED', 'PAID', 'COMPLETED', 'CANCELLED', 'CLOSED')),
    method VARCHAR(20),
    gateway_payment_id VARCHAR(40),
    failure_reason VARCHAR(200),
    attempts INT NOT NULL DEFAULT 0,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    expires_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_gateway_order_user ON gateway_order(user_id, created_at DESC);
CREATE INDEX idx_gateway_order_session ON gateway_order(session_id);
