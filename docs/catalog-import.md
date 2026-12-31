# Jewellery catalog import

The optional catalog contains 2,160 fictional products across 10 categories. Each design comes in three gold purities and six weight variants. The frontend includes 360 original SVG illustrations, shared across weight variants. These are illustrations, not product photographs. Replace the sample names, stock and making charges with verified inventory before selling.

The SQL file is `docs/sql/jewellery-catalog.sql`. It adds missing product names and leaves existing rows unchanged. It does not create gold rates or orders. It is never run automatically.

## Local import

Back up any database you intend to use. Start the intended local PostgreSQL database and backend so the product table exists. From the backend directory, with the default Compose project running, use PowerShell

```powershell
Get-Content docs/sql/jewellery-catalog.sql | docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -v ON_ERROR_STOP=1'
```

This imports into the database configured in that Compose project. Check the target first if you have changed your Compose configuration. Deploy the frontend illustrations alongside the backend catalog. The catalog count is available at `/api/products/count`.

## Regenerate

Run `python scripts/generate_jewellery_catalog.py` from the backend directory. This rewrites the seed and matching frontend illustrations.
