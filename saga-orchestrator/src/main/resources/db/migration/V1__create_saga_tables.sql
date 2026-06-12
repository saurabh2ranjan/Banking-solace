-- Saga state table — persists lifecycle of every orchestrated workflow
CREATE TABLE saga_state (
    id               VARCHAR(36)   NOT NULL PRIMARY KEY,
    saga_type        VARCHAR(50)   NOT NULL,        -- PAYMENT, ACCOUNT_CREATE, ACCOUNT_CLOSE
    correlation_id   VARCHAR(36)   NOT NULL,        -- paymentId or accountId used to match reply events
    status           VARCHAR(20)   NOT NULL,        -- INITIATED, PROCESSING, COMPLETED, FAILED, TIMEOUT
    request_payload  TEXT,                          -- JSON snapshot of the original request
    result_payload   TEXT,                          -- JSON snapshot of the final result
    failure_reason   VARCHAR(500),
    created_at       TIMESTAMP     NOT NULL,
    updated_at       TIMESTAMP
);

CREATE INDEX idx_saga_correlation ON saga_state (correlation_id);
CREATE INDEX idx_saga_status      ON saga_state (status);
CREATE INDEX idx_saga_type_status ON saga_state (saga_type, status);
