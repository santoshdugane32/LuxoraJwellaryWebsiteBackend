# Order tracking and product reviews

## Tracking

Customers can open My Orders to see the status, timestamped history, carrier and tracking number. The page refreshes every 15 seconds while visible. Admins can update order status and save carrier details in Admin Orders.

The status comes from the store's order records. Carrier events and GPS locations require a shipping-provider integration and are not fetched automatically.

## Reviews

Select View reviews on a product card to read ratings and comments. Signed-in customers with a delivered purchase can submit or update one review per product. Reviews show a verified-buyer label without exposing email addresses.

The backend provides `GET /api/products/{id}/reviews?page=0`, `GET /api/reviews/products/{id}/mine` and `POST /api/reviews/products/{id}`. The POST body contains `rating` and `comment`. Admin tracking updates use `PUT /api/admin/orders/{id}/tracking` with `shippingCarrier` and `trackingNumber`.

The release adds a product review table and two order columns. The existing Hibernate schema update setting creates them on startup. Back up the production database and verify the schema change in staging before release.
