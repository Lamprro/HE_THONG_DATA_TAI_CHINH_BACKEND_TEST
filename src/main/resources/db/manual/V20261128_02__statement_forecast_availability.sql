-- Store the forecast cutoff input separately from the source publication date.
ALTER TABLE financial_statements
    ADD COLUMN IF NOT EXISTS forecast_available_at timestamptz,
    ADD COLUMN IF NOT EXISTS forecast_availability_source text;

CREATE OR REPLACE FUNCTION set_statement_forecast_availability() RETURNS trigger
LANGUAGE plpgsql
SET search_path FROM CURRENT
AS $$
DECLARE
    period_end date;
BEGIN
    IF NEW.published_at IS NOT NULL THEN
        NEW.forecast_available_at := NEW.published_at;
        NEW.forecast_availability_source := 'PUBLISHED_AT';
    ELSE
        SELECT end_date INTO STRICT period_end
        FROM financial_periods WHERE id = NEW.financial_period_id;

        IF (NEW.created_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date - period_end <= 90 THEN
            NEW.forecast_available_at := NEW.created_at;
            NEW.forecast_availability_source := 'CREATED_AT';
        ELSE
            NEW.forecast_available_at := period_end::timestamp AT TIME ZONE 'Asia/Ho_Chi_Minh';
            NEW.forecast_availability_source := 'PERIOD_END';
        END IF;
    END IF;
    RETURN NEW;
END;
$$;

DROP TRIGGER IF EXISTS trg_statement_forecast_availability ON financial_statements;
CREATE TRIGGER trg_statement_forecast_availability
    BEFORE INSERT OR UPDATE OF published_at, created_at, financial_period_id,
        forecast_available_at, forecast_availability_source ON financial_statements
    FOR EACH ROW EXECUTE FUNCTION set_statement_forecast_availability();

-- Use the same rule for existing rows and every subsequent build.
UPDATE financial_statements
SET forecast_available_at = NULL
WHERE forecast_available_at IS NULL OR forecast_availability_source IS NULL;
