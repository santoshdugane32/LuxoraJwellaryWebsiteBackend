# Scaling Jwellary

The application now serves paginated catalog results with prices included, batches cart price requests, and keeps a bounded 10-second catalog cache per instance. Public catalog responses can be cached for 15 seconds. Checkout still calculates prices and reserves inventory in the database. Catalog stock can lag by the cache lifetime.

Admin product management and order history are paginated. Simultaneous misses for the same catalog page share a database load within each instance. Search results are not stored in the instance cache.

## Deployment planning

The existing Compose file is a single-instance deployment. Its fixed container name, host port and resource limits prevent simply starting multiple replicas. Keep it unchanged until the production topology is planned.

For a larger deployment, serve the built frontend and product images from a CDN, distribute API traffic across multiple backend instances behind a load balancer, and use a shared PostgreSQL primary. Keep payment and inventory writes on the primary. Allocate the database connection budget across all replicas, leaving room for operational connections. Set the Hikari pool size per replica accordingly.

Run scheduled gold-rate refresh on one instance only. Set `GOLDRATE_REFRESH_ENABLED=false` on the other API replicas and leave it enabled on the designated refresh instance. All instances read the saved rate from the shared database. Arrange a replacement refresh instance if the designated one fails.

For order history, consider a PostgreSQL index on `orders (user_email, id DESC)` after checking the existing indexes and query plans. Large catalog search workloads may need a dedicated search index.

## Capacity validation

10,000 concurrent users does not specify requests per second. Estimate requests per user per second, the browsing/checkout mix and peak duration. In a staging environment, measure response latency, error rate, database connection waits, CPU, memory, payment-provider latency and inventory lock waits as traffic rises. Validate checkout and cancellation with test payments. Choose replica count and database capacity from measured results and retain headroom for failures.

No production infrastructure was changed or 10,000-user capacity verified by these application changes.

## Local staging verification

`compose.staging.yml` provides an isolated app, PostgreSQL and Redis on local port 18080. Start it with `docker compose -p jwellary-staging-check -f compose.staging.yml up -d --build --wait`. After the app has created its tables, load the fictional fixture using `docker compose -p jwellary-staging-check -f compose.staging.yml exec -T postgres psql -U staging -d luxora -v ON_ERROR_STOP=1 < docs/sql/staging-seed.sql` in a shell that supports input redirection. In PowerShell, pipe `Get-Content docs/sql/staging-seed.sql` instead. Run `python scripts/local_catalog_load.py --users 10000 --concurrency 100 --rounds 2` from the backend directory. Stop the staging project with `docker compose -p jwellary-staging-check -f compose.staging.yml down`.

The local check completed 20,000 catalog requests from 10,000 virtual users in 90.15 seconds with zero HTTP errors, 221.9 requests per second, p95 597 ms and p99 1068 ms. The client limited active requests to 100 and measured HTTP latency excluding client queue time. This was a browsing-only run with 1,000 fictional products. It used a locally packaged JAR with cached Java and PostgreSQL images because the Docker registry was unreachable. The production Docker image and live deployment remain unverified. Test the exact release image, real infrastructure, checkout and payment sandbox before setting a production capacity target.

### Release image and multi-instance test

Build the release with `mvn -B package` followed by `docker build --build-context artifact=./target -f Dockerfile.release -t jwellary-release-check:local .`. Start four local replicas with `docker compose -p jwellary-staging-check -f compose.staging.yml -f compose.scale-test.yml -f compose.release-test.yml up -d --no-build --scale app=4 --wait`. Load the staging fixture after startup. Run `docker compose -p jwellary-staging-check -f compose.staging.yml -f compose.scale-test.yml -f compose.release-test.yml run --rm --no-deps -e REQUESTS=10000 -e CONCURRENCY=10000 load` with `TEST_REQUESTS=10000` and `TEST_CONCURRENCY=10000` set for Compose interpolation. Stop the same project after testing.

The release image started successfully on four local replicas behind a catalog-caching proxy. A burst of 10,000 client requests completed with zero errors, 644.4 requests/second, p95 10.9 seconds and p99 11.2 seconds. Peak connected in-flight requests observed by the client were 5,066. This does not establish 10,000 simultaneous connected requests or acceptable production latency. The run used a cached PostgreSQL image and local hardware. Checkout, real payments and production infrastructure were not tested. The live deployment still requires the release workflow to run on the intended revision.

## Remaining production work

- Provision and measure the load balancer, API replicas, shared PostgreSQL and CDN in staging. The existing Compose file remains a single-instance configuration.
- Configure operational monitoring for request latency, errors, database pool waits, inventory lock waits and gold-rate refresh failures.
- Validate payment reconciliation when a customer closes the browser after paying. The current checkout depends on the browser submitting the payment confirmation.
- Define a safe process for expiring abandoned reservations after checking payment status. Pending orders currently retain stock until cancelled.
- Test a realistic browsing and checkout mix against staging, including instance failures and database recovery. Record throughput, p95/p99 latency and error rates before setting capacity targets.
