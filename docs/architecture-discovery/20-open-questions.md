# 20 — Open questions

1. Is a first `ROLE_ADMIN` created by SQL, and where is that procedure documented?
2. Should `PENDING` remain a legal admin target? Checkout never sets it.
3. Should payment `CANCELLED` be written by expiration? Today the order is cancelled and the payment row can stay `REQUIRES_ACTION`.
4. Must Paystack idempotency keys be the same string as `payments.idempotency_key`? The provider class should be checked before changing retries.
5. What is the business TTL for a held stock reservation? The code uses `payment.intent-ttl-minutes` default 45. That may be a technical default, not a commercial rule.
6. Is currency always `GHS`? The entity default string is `USD`.
7. Are prices allowed to change between add-to-cart and checkout? Checkout uses the live price and does not warn.
8. Should logout-all revoke every access token immediately? The code does not.
9. Is the literal dev webhook secret acceptable on a laptop only? It must not be reused in any shared environment.
10. Was AWS staging destroyed, and is the Terraform state local and stale? This assessment did not call AWS.
11. Should HTTP 5xx on payment verification retry? The policy returns false. Product input is required.
12. Should a wrapped `CannotAcquireLockException` retry? The classifier says transient. The policy says no.
13. Is email ever required, or is the in-app inbox the only channel?
14. Are there legal retention rules for orders, payments, and notifications? None are in the repository.
15. Does `BookServiceImpl.delete` succeed when order items reference the book? The FK is `ON DELETE RESTRICT`. The service does not catch that case in the method body. Uncertainty: the exception type the client sees.
16. Does `carts.user_id` need a unique constraint before production data exists?
17. Which test profile should CI use for Testcontainers versus the service MySQL? Both can run. CI currently sets `test`.
18. Is `global-bundle.pem` required at runtime for RDS, and is it safe to commit? It was not read.
