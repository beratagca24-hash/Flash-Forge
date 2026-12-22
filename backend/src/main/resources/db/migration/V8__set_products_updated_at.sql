-- CAT-001: products are written through JPA, which does not touch updated_at. The database sets it, so the
-- timestamp comes from the database clock like every other persistent timestamp (ADR-009).

CREATE FUNCTION set_updated_at() RETURNS TRIGGER
    LANGUAGE plpgsql
AS $$
BEGIN
    NEW.updated_at := clock_timestamp();
    RETURN NEW;
END;
$$;

CREATE TRIGGER products_set_updated_at
    BEFORE UPDATE ON products
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
