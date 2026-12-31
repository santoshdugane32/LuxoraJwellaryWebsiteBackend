# Redis cache

Redis shares short-lived catalog pages between backend instances. PostgreSQL remains the source of truth for rates, orders, payments and stock. Pricing reads the latest domestic benchmark directly from PostgreSQL on each request.

## Local development

From `Jwellary_Backend_fix` run:

```powershell
docker compose -p jwellary-redis-local -f compose.redis.yml up -d
```

The backend defaults to `localhost:6379`. Set `REDIS_HOST` and `REDIS_PORT` for another Redis endpoint. If Redis is unavailable, the application falls back to local caching and database reads. Set `REDIS_CACHE_ENABLED=false` to disable the shared cache.

The local container can be stopped with:

```powershell
docker compose -p jwellary-redis-local -f compose.redis.yml stop
```

## Cache behavior

- Catalog pages expire after 10 seconds in Redis and may also be cached briefly in the application and browser.
- Domestic pricing bypasses the cache so other instances can see committed benchmark updates on their next read.
- Stock and final checkout amounts are never decided from cached catalog values.
- Connection failures pause Redis attempts for 10 seconds before retrying.
- Cache hit, miss and failure totals are logged at most once per minute when shared-cache reads occur. Totals are per backend instance and reset on restart.

The main `docker-compose.yml` includes a Redis service on the app's `cache-network`. The app connects to `redis:6379`. Redis has no published host port in this setup. The cache is disposable and persistence is disabled. The separate `compose.redis.yml` remains available for running a backend directly on the host.

The main Compose file uses the configured application image. Build and publish the updated backend image before deploying it. Existing PostgreSQL volumes and deployment settings remain unchanged.

## Integration test

With local Redis running, set `REDIS_INTEGRATION_TEST=true` and run the backend Maven tests. The opt-in test uses unique keys and removes its own entries afterward.
