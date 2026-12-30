# Mock order and payment APIs

All endpoints use the bearer token's customer identity. Each account starts with three orders and settled payments. Order 1001 is processing, 1002 is delivered and 1003 has shipped. To create a separate demo customer, set `RESOLVE_DEMO_CUSTOMER` to a new email address and supply `RESOLVE_DEMO_PASSWORD` securely (12 or more characters, at most 72 UTF-8 bytes) before starting the API. This customer also has a historical refund for order 1004. Existing accounts remain unchanged. Omit both settings to disable this fixture.

- `GET /api/v1/orders` lists orders. Append `/{id}` to read one.
- `GET /api/v1/orders/{id}/payment` returns charged and refunded amounts in INR, plus settlement status.
- `POST /api/v1/orders/{id}/actions` requires a unique `Idempotency-Key` header and a confirmed JSON request such as `{"action":"REFUND","amount":500,"confirmed":true}`. Use CANCEL or ADDRESS before dispatch, RETURN after delivery, and REFUND for an eligible payment. ADDRESS requires an address. Only one refund is allowed per payment, including partial settlements. High-value refunds require the chat approval flow.
- `GET /api/v1/orders/{id}/actions` with the original header looks up the confirmed receipt. Retry with the same key and payload after an uncertain response. A reused key with a different action, order or relevant input returns HTTP 409.

For fault testing set `MOCK_ORDERS_FAULT` to `fail` or `timeout` for order service failures, `payment-fail` to fail a refund before settlement or `payment-timeout` to drop the payment acknowledgement after settlement. The last case reconciles the receipt without a second debit. All payment operations use the local database.
