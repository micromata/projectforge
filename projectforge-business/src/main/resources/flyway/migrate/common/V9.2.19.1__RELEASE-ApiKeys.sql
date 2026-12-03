-- Api keys of users for machine clients of the api (/api/v1/...): one row per key, only its SHA-256 hash is stored.
CREATE TABLE T_PF_API_KEY (
    pk           BIGINT                      NOT NULL,
    user_fk      BIGINT                      NOT NULL,
    name         CHARACTER VARYING(255)      NOT NULL,
    key_prefix   CHARACTER VARYING(20)       NOT NULL,
    key_hash     CHARACTER VARYING(64)       NOT NULL,
    scopes       CHARACTER VARYING(1000)     NOT NULL,
    valid_until  DATE                        NOT NULL,
    allowed_ips  CHARACTER VARYING(1000),
    created      TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    last_used    TIMESTAMP WITHOUT TIME ZONE,
    last_used_ip CHARACTER VARYING(50)
);

ALTER TABLE T_PF_API_KEY
    ADD CONSTRAINT t_pf_api_key_pkey PRIMARY KEY (pk);

-- Globally unique: the key alone identifies its row.
ALTER TABLE T_PF_API_KEY
    ADD CONSTRAINT unique_t_pf_api_key_hash UNIQUE (key_hash);

ALTER TABLE T_PF_API_KEY
    ADD CONSTRAINT fk_t_pf_api_key_user FOREIGN KEY (user_fk) REFERENCES T_PF_USER (pk);

CREATE INDEX idx_fk_t_pf_api_key_user
    ON T_PF_API_KEY (user_fk);

-- Rollback:
-- DROP TABLE T_PF_API_KEY;
