-- ProjectForge as a product of the Micromata Hub (dev-docs/m-hub.md, platform contract): the binding of the one
-- tenant of the Hub, the groups mirrored from the Hub, the token ids seen once (launch tokens, events) and the
-- sessions of the Hub logged out. Empty and unused unless projectforge.m-hub.enabled.
CREATE TABLE T_PF_M_HUB_TENANT
(
    pk                      BIGINT                      NOT NULL,
    issuer                  CHARACTER VARYING(320)      NOT NULL,
    external_id             CHARACTER VARYING(128)      NOT NULL,
    name                    CHARACTER VARYING(320),
    status                  CHARACTER VARYING(20)       NOT NULL,
    admin_group_external_id CHARACTER VARYING(128),
    created                 TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    last_update             TIMESTAMP WITHOUT TIME ZONE NOT NULL
);

ALTER TABLE T_PF_M_HUB_TENANT
    ADD CONSTRAINT t_pf_m_hub_tenant_pkey PRIMARY KEY (pk);

ALTER TABLE T_PF_M_HUB_TENANT
    ADD CONSTRAINT unique_t_pf_m_hub_tenant UNIQUE (issuer, external_id);

CREATE TABLE T_PF_M_HUB_GROUP
(
    pk          BIGINT                 NOT NULL,
    external_id CHARACTER VARYING(128) NOT NULL,
    group_fk    BIGINT                 NOT NULL
);

ALTER TABLE T_PF_M_HUB_GROUP
    ADD CONSTRAINT t_pf_m_hub_group_pkey PRIMARY KEY (pk);

ALTER TABLE T_PF_M_HUB_GROUP
    ADD CONSTRAINT unique_t_pf_m_hub_group_external_id UNIQUE (external_id);

ALTER TABLE T_PF_M_HUB_GROUP
    ADD CONSTRAINT unique_t_pf_m_hub_group_group UNIQUE (group_fk);

ALTER TABLE T_PF_M_HUB_GROUP
    ADD CONSTRAINT fk_t_pf_m_hub_group_group FOREIGN KEY (group_fk) REFERENCES T_GROUP (pk);

CREATE TABLE T_PF_M_HUB_JTI
(
    pk      BIGINT                      NOT NULL,
    issuer  CHARACTER VARYING(320)      NOT NULL,
    jti     CHARACTER VARYING(320)      NOT NULL,
    expires TIMESTAMP WITHOUT TIME ZONE NOT NULL
);

ALTER TABLE T_PF_M_HUB_JTI
    ADD CONSTRAINT t_pf_m_hub_jti_pkey PRIMARY KEY (pk);

ALTER TABLE T_PF_M_HUB_JTI
    ADD CONSTRAINT unique_t_pf_m_hub_jti UNIQUE (issuer, jti);

CREATE INDEX idx_t_pf_m_hub_jti_expires
    ON T_PF_M_HUB_JTI (expires);

CREATE TABLE T_PF_M_HUB_LOGOUT
(
    pk               BIGINT                      NOT NULL,
    sid              CHARACTER VARYING(320),
    user_external_id CHARACTER VARYING(128),
    logged_out_at    TIMESTAMP WITHOUT TIME ZONE NOT NULL
);

ALTER TABLE T_PF_M_HUB_LOGOUT
    ADD CONSTRAINT t_pf_m_hub_logout_pkey PRIMARY KEY (pk);

CREATE INDEX idx_t_pf_m_hub_logout_sid
    ON T_PF_M_HUB_LOGOUT (sid);

CREATE INDEX idx_t_pf_m_hub_logout_user
    ON T_PF_M_HUB_LOGOUT (user_external_id);

-- Rollback (no other table refers to these):
-- DROP TABLE T_PF_M_HUB_LOGOUT;
-- DROP TABLE T_PF_M_HUB_JTI;
-- DROP TABLE T_PF_M_HUB_GROUP;
-- DROP TABLE T_PF_M_HUB_TENANT;
-- DELETE FROM t_flyway_schema_version WHERE version = '9.2.24.1';
