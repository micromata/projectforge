-- Read state of the observers of a data transfer area: unread uploads (menu badge) and when the area was seen last
-- (new files are marked).
CREATE TABLE t_plugin_datatransfer_read_state (
    pk        BIGINT  NOT NULL,
    area_fk   BIGINT  NOT NULL,
    user_fk   BIGINT  NOT NULL,
    last_seen TIMESTAMP WITHOUT TIME ZONE,
    unread    BOOLEAN NOT NULL
);

ALTER TABLE t_plugin_datatransfer_read_state
    ADD CONSTRAINT t_plugin_datatransfer_read_state_pk PRIMARY KEY (pk);

ALTER TABLE t_plugin_datatransfer_read_state
    ADD CONSTRAINT unique_t_plugin_datatransfer_read_state UNIQUE (area_fk, user_fk);

CREATE INDEX idx_t_plugin_datatransfer_read_state_user
    ON t_plugin_datatransfer_read_state (user_fk);
