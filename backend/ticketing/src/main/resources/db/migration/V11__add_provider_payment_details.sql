ALTER TABLE orders
    ADD COLUMN provider_payment_id VARCHAR(255),
    ADD COLUMN provider_checkout_url VARCHAR(2048),
    ADD CONSTRAINT uq_orders_provider_payment_id
        UNIQUE (provider_payment_id);