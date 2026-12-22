# 07 — API inventory

Eight controllers. Thirty-five mappings. Success codes are the `ResponseEntity` status in the controller unless the method returns a bare object, in which case Spring uses 200. Error bodies come from `GlobalSecurityExceptionHandler` or the security entry point. This catalogue does not restate every validation annotation. Request DTOs use Bean Validation where the controller parameter is `@Valid`.

Versioning is inconsistent: only notifications use `/api/v1`.

## Identity — `AuthController` `/api/auth`

| Method | Path | Auth | Request | Success | Service |
|---|---|---|---|---|---|
| POST | `/register` | public | `RegisterRequest` | 201 text | `UserService.register` |
| POST | `/login` | public | `LoginRequest` | 200 `JwtResponse` | `login` |
| POST | `/refresh` | public | refresh body | 200 `JwtResponse` | `refresh` |
| POST | `/logout` | authenticated | access and refresh | 204 | `logout` |
| POST | `/logout-all` | authenticated | access token, principal name | 204 | `logoutAll` |

Register and login are not idempotent. Refresh rotates state and is not safe to retry with the same refresh token after success. Logout is safe to retry only until the access token is blacklisted; a second call with the same access token is 401.

## Catalogue — `BookController`

| Method | Path | Auth | Success | Service |
|---|---|---|---|---|
| GET | `/api/books` | public | 200 page | `findAll` |
| GET | `/api/books/{id}` | public | 200 `BookResponse` | `findById` |
| GET | `/api/books/isbn/{isbn}` | public | 200 | `findByIsbn` |
| POST | `/api/admin/books` | ADMIN | 201 | `create` |
| PUT | `/api/admin/books/{id}` | ADMIN | 200 | `update` |
| PATCH | `/api/admin/books/{id}/stock` | ADMIN | 200 | `updateStock` |
| DELETE | `/api/admin/books/{id}` | ADMIN | 204 | `delete` |

Query parameters for list: `category`, `author`, `search`, plus pageable. Create conflicts on ISBN.

## Cart — `CartController` `/api/cart` authenticated

| Method | Path | Success | Service |
|---|---|---|---|
| GET | `/api/cart` | 200 `CartResponse` | `getCart` |
| POST | `/api/cart/items` | 201 | `addItem` |
| PATCH | `/api/cart/items/{bookId}` | 200 | `updateItemQuantity` |
| DELETE | `/api/cart/items/{bookId}` | 200 | `removeItem` |
| DELETE | `/api/cart` | 200 | `clearCart` |

Add is not idempotent. Repeating it increases quantity.

## Orders

| Method | Path | Auth | Success | Service |
|---|---|---|---|---|
| POST | `/api/orders/checkout` | user | 201 `OrderResponse` | `checkout` |
| GET | `/api/orders` | user | 200 page | `findByUser` |
| GET | `/api/orders/{id}` | user | 200 | `findById` |
| GET | `/api/admin/orders` | ADMIN | 200 page | `findAll` |
| PATCH | `/api/admin/orders/{id}/status` | ADMIN | 200 | `updateStatus` |

Checkout is not idempotent.

## Payments

| Method | Path | Auth | Success | Service |
|---|---|---|---|---|
| POST | `/api/payments/intent` | user | 200 `PaymentIntentResponse` | `createIntent` |
| POST | `/api/payments/webhook/{provider}` | public | 200 or empty | `handleWebhook` |
| GET | `/api/payments/order/{orderId}` | user | 200 | `findByOrder` |
| GET | `/api/payments/verify/{reference}` | user | 200 | `verifyByReference` |
| GET | `/api/admin/payments` | ADMIN | 200 page | `findAllAdmin` |
| GET | `/api/admin/payments/{id}` | ADMIN | 200 | `findByIdAdmin` |
| POST | `/api/admin/payments/{id}/refund` | ADMIN | 200 | `refund` |

Intent requires header `Idempotency-Key`. Same key is idempotent. Verify is safe once `SUCCEEDED`. Verify before the provider has captured returns 409.

## Notifications — `NotificationController` `/api/v1/notifications` authenticated

| Method | Path | Success | Service call |
|---|---|---|---|
| GET | `/api/v1/notifications` | 200 page | `getNotifications(userId, pageable)` |
| GET | `/unread` | 200 page | `getUnreadNotifications` |
| GET | `/unread-count` | 200 integer | `getUnreadCount` |
| PUT | `/{notificationId}/read` | 200 | `markAsRead(userId, notificationId)` |
| PATCH | `/{id}/read` | intended 200 | `markAsRead(id, userId)` **argument order is reversed** |
| PATCH | `/read-all` | 200 count | `markAllAsRead(userId)` |

Two routes mark one notification as read. PUT matches the service signature `markAsRead(Long recipientId, Long notificationId)`. PATCH does not.

## Inconsistencies

- Prefix `/api` versus `/api/v1`.
- Register returns plain text. Other writes return JSON.
- 201 versus 200 is not uniform (register, book create, cart add, and checkout return 201; payment intent and cart updates return 200; logout returns 204).
- Error JSON from the security entry point uses `status`, `error`, `message`, `path`. Domain errors use `ErrorCode` through the handler. Clients see two shapes.
- Pagination is Spring page/size on some lists and a raw integer for unread count and mark-all.
- Idempotency exists for payments only.
