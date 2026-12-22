-- CAM-001: campaigns are written through JPA, which does not touch updated_at (see V8).
CREATE TRIGGER campaigns_set_updated_at
    BEFORE UPDATE ON campaigns
    FOR EACH ROW EXECUTE FUNCTION set_updated_at();
