-- Social media profiles of an address (LinkedIn, XING, Instagram …) as json: [{"type":"LINKEDIN","value":"…"}].
ALTER TABLE t_address ADD COLUMN social_profiles VARCHAR(10000);

-- Rollback:
-- ALTER TABLE t_address DROP COLUMN IF EXISTS social_profiles;
-- DELETE FROM t_flyway_schema_version WHERE version = '9.2.18.1';
