# Events and recovery

Each conversation update writes a notification, a factual snapshot and an outbox row in the same transaction as the message. The authenticated endpoints `GET /api/v1/notifications` and `GET /api/v1/memory` show the latest 50 updates and 20 conversation summaries for the user. Snapshots include order status at update time. Actions always use current order data.

The default local setup needs no external broker or mail service. Unpublished rows remain in the database. Writes are limited per identity or unauthenticated client IP to 60 per minute in each API instance. Set `RESOLVE_RATE` to tune this limit. A configured Redis outage activates a per-instance fallback for 30 seconds. This can temporarily allow extra requests across replicas.

## Local integration

From the repository root, run the following commands with Docker Compose installed.

```sh
docker compose --profile events up -d redis kafka
export RESOLVE_KAFKA=localhost:9092
export RESOLVE_REDIS=redis://localhost:6379
./dev
```

The Kafka topics are `resolve.chat` and `resolve.chat.dlt`. Provision both if topic auto-creation is disabled. Each event includes its ID, chat ID and latest message sequence. Consumers should deduplicate by event ID, since delivery is at least once. Rows are leased for 30 seconds and marked published only after acknowledgement. A broker failure triggers capped exponential backoff and a 30-second circuit break after three consecutive errors. Oversized records are routed to the dead-letter topic on the next attempt. Broker outages keep regular records queued for retry. The development Compose broker uses plaintext and ephemeral storage.

To check recovery, stop Kafka, send a message, confirm its notification appears, then start Kafka again. Inspect pending rows with the query below. Processed outbox rows also serve as notification history. Apply a retention policy before production use.

```sql
select id, attempts, due, dead_letter from outbox where published_at is null;
```

## Optional email

Mail delivery requires both a Spring mail sender and an explicit comma-separated `RESOLVE_MAIL_RECIPIENTS` list of verified customer addresses. Use a local SMTP capture server for testing. Set `SPRING_MAIL_HOST` and `SPRING_MAIL_PORT` to the local server and configure SMTP connection, read and write timeouts in Spring mail properties. Ticket updates to listed recipients contain a generic sign-in prompt. SMTP failures leave delivery pending for another attempt. Leave the list empty to keep delivery disabled.

## Delivery tests

From backend run `mvn -Dresolve.containers=true -Dtest=DeliveryContainersTest,EventsTest test` with Docker available. The integration suite verifies that a failed publication and failed email remain pending, delivers them to isolated Kafka and Mailpit containers, checks topic and dead-letter contents, and shares Redis limits across two clients before exercising the offline fallback. The suite does not send external mail. Local SMTP uses only generated fixture addresses.

Removing an address from the recipient list leaves its pending messages unsent. These rows do not block mail to other recipients. Re-enabling an address resumes pending delivery.
