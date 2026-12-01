CREATE TABLE IF NOT EXISTS local_ai_public_forecasts (
    security_id uuid NOT NULL REFERENCES securities(id),
    package_version text NOT NULL,
    cutoff date NOT NULL,
    public_result jsonb NOT NULL,
    visible boolean NOT NULL,
    published_at timestamptz NOT NULL DEFAULT now(),
    changed_by text NOT NULL,
    PRIMARY KEY (security_id, package_version)
);
CREATE INDEX IF NOT EXISTS local_ai_public_forecasts_history
    ON local_ai_public_forecasts (security_id, cutoff DESC, published_at DESC, package_version DESC)
    WHERE visible;
