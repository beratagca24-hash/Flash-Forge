-- CAM-002: a campaign price must be greater than zero (DatabaseDesign.md §3.3, price rule of 21.12.2026).
-- V2 allowed 0; V2 is not edited. sale_price <= products.unit_price compares two tables, so it is checked by
-- the application with the product row locked, not here.
ALTER TABLE campaign_products
    DROP CONSTRAINT ck_campaign_products_sale_price_non_negative,
    ADD CONSTRAINT ck_campaign_products_sale_price_positive CHECK (sale_price > 0);
