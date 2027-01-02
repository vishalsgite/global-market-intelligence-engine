-- Each synthetic cycle owns one checkpoint. Seal it to the generic batch API.
-- Its opaque cursor pins the complete plan and its version counts contiguous durable receipts.
ALTER TABLE checkpoint ADD COLUMN news_cycle boolean NOT NULL DEFAULT false;
ALTER TABLE checkpoint ADD CONSTRAINT news_cycle_shape CHECK (NOT news_cycle OR (
    category = 'PUBLICATION' AND cursor_kind = 'OPAQUE' AND cursor_value ~ '^[a-f0-9]{64}$'
    AND sealed AND pending_cursor IS NULL AND version BETWEEN 0 AND 512
));

CREATE TABLE news_receipt (
    provider varchar(128) NOT NULL,
    dataset varchar(128) NOT NULL,
    route varchar(32) NOT NULL,
    environment varchar(32) NOT NULL,
    partition_id varchar(128) NOT NULL,
    version bigint NOT NULL CHECK (version BETWEEN 1 AND 512),
    generation uuid NOT NULL,
    receipt jsonb NOT NULL CHECK (
        jsonb_typeof(receipt) = 'object' AND receipt ? 'planHash' AND octet_length(receipt::text) <= 131072
    ),
    PRIMARY KEY (provider, dataset, route, environment, partition_id, version),
    FOREIGN KEY (provider, dataset, route, environment, partition_id) REFERENCES checkpoint ON DELETE CASCADE
);
GRANT SELECT, INSERT ON news_receipt TO gmie_fixture_runtime;

-- A receipt must commit together with its exact owner and version. Earlier receipt generations
-- remain immutable on takeover. V2 checks expiry at progress and at initial checkpoint insertion.
CREATE FUNCTION verify_news_receipt() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, gmie_fixture AS $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM checkpoint c
        WHERE (c.provider,c.dataset,c.route,c.environment,c.partition_id) =
              (NEW.provider,NEW.dataset,NEW.route,NEW.environment,NEW.partition_id)
          AND c.news_cycle AND c.version = NEW.version AND c.generation = NEW.generation
          AND c.cursor_value = NEW.receipt->>'planHash'
    ) THEN
        RAISE EXCEPTION 'Invalid fixture news receipt transition' USING ERRCODE = '23514';
    END IF;
    RETURN NULL;
END
$$;
CREATE CONSTRAINT TRIGGER news_receipt_version AFTER INSERT ON news_receipt
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION verify_news_receipt();
CREATE CONSTRAINT TRIGGER news_owner_expiry AFTER UPDATE OF generation ON checkpoint
DEFERRABLE INITIALLY DEFERRED FOR EACH ROW WHEN (NEW.news_cycle)
EXECUTE FUNCTION enforce_fixture_commit_expiry();

-- A publisher deadline can shorten independently of the transport deadline.
-- Keep the V2 conservative floor even when purge selects only that dependency.
CREATE FUNCTION retain_news_floor() RETURNS trigger
LANGUAGE plpgsql SET search_path = pg_catalog, gmie_fixture AS $$
BEGIN
    INSERT INTO replay_floor(provider,dataset,floor_ns) VALUES (OLD.provider,OLD.dataset,fixture_now_ns())
    ON CONFLICT (provider,dataset) DO UPDATE SET floor_ns=greatest(replay_floor.floor_ns,excluded.floor_ns);
    RETURN OLD;
END
$$;
CREATE TRIGGER news_replay_floor BEFORE DELETE ON checkpoint
FOR EACH ROW WHEN (OLD.news_cycle) EXECUTE FUNCTION retain_news_floor();
