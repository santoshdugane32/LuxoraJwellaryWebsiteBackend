-- Run only against the isolated jwellary-staging-check database.
INSERT INTO gold_rate (gold24k, gold22k, source, benchmark, updated_at)
VALUES (12500, 11458, 'DOMESTIC', 'Local staging fixture', CURRENT_TIMESTAMP);

INSERT INTO product (name, category, stock, purity, weight_in_grams, making_charge_percent)
SELECT 'Staging jewellery ' || n,
       (ARRAY['Ring', 'Chain', 'Bangle', 'Earrings'])[1 + (n % 4)],
       100, 22, 1.0 + (n % 20) * 0.25, 12.0
FROM generate_series(1, 1000) AS n;
