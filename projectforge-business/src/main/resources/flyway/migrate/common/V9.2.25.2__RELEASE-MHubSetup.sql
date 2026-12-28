-- ProjectForge as a product of the Micromata Hub (dev-docs/m-hub.md, C4): the setup of an instance by its connector,
-- recorded when it starts (finished null) and when it finished (an empty database or test data). One row at most,
-- pk 1: a second setup, of another process too, is refused by the key. A row not finished is a setup that failed or
-- was interrupted (never set up again); a database with entries but no row wasn't set up by the connector. Empty and
-- unused unless projectforge.m-hub.enabled.
CREATE TABLE T_PF_M_HUB_SETUP
(
    pk       BIGINT                      NOT NULL,
    target   CHARACTER VARYING(20)       NOT NULL,
    started  TIMESTAMP WITHOUT TIME ZONE NOT NULL,
    finished TIMESTAMP WITHOUT TIME ZONE
);

ALTER TABLE T_PF_M_HUB_SETUP
    ADD CONSTRAINT t_pf_m_hub_setup_pkey PRIMARY KEY (pk);

ALTER TABLE T_PF_M_HUB_SETUP
    ADD CONSTRAINT t_pf_m_hub_setup_one CHECK (pk = 1);

-- Rollback (no other table refers to it):
-- DROP TABLE T_PF_M_HUB_SETUP;
-- DELETE FROM t_flyway_schema_version WHERE version = '9.2.25.2';
