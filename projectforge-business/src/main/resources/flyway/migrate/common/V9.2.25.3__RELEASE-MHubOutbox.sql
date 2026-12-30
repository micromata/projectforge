-- ProjectForge as a product of the Micromata Hub (dev-docs/m-hub.md, C5): the outbox of the mails. In the Hub mode
-- ProjectForge sends no mail itself: a mail is written here, one row per recipient that is a user of the Hub (its
-- external id), with its subject and the path of its link. The connector takes the ids over into the outbox of the
-- platform (contract 9; taken: when) and asks for subject, link and recipient when the platform fetches the entry
-- (internal interface /outbox). Rows are deleted 30 days after they were written. Empty and unused unless
-- projectforge.m-hub.enabled.
CREATE TABLE T_PF_M_HUB_OUTBOX
(
    pk               BIGINT                      NOT NULL,
    created          TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    user_external_id CHARACTER VARYING(128)      NOT NULL,
    subject          CHARACTER VARYING(1000)     NOT NULL,
    link             CHARACTER VARYING(2048),
    taken            TIMESTAMP WITHOUT TIME ZONE
);

ALTER TABLE T_PF_M_HUB_OUTBOX
    ADD CONSTRAINT t_pf_m_hub_outbox_pkey PRIMARY KEY (pk);

CREATE INDEX idx_t_pf_m_hub_outbox_created
    ON T_PF_M_HUB_OUTBOX (created);

-- Rollback (no other table refers to it):
-- DROP TABLE T_PF_M_HUB_OUTBOX;
-- DELETE FROM t_flyway_schema_version WHERE version = '9.2.25.3';
