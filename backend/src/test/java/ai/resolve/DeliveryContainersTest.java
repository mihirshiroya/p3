package ai.resolve;

import java.net.URI;
import java.net.http.*;
import java.time.Duration;
import java.util.*;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import static org.junit.jupiter.api.Assertions.*;

/** Run explicitly with -Dresolve.containers=true. All services use isolated ephemeral ports. */
@EnabledIfSystemProperty(named = "resolve.containers", matches = "true")
class DeliveryContainersTest {
    @Test
    void queuedWorkSurvivesOutagesAndIsDeliveredToLocalServices() throws Exception {
        var fixture = new EventsTest();
        fixture.setup();
        var db = fixture.db;
        var recipients = List.of("customer@example.test");
        db.update("insert into users values(?,'unused','CUSTOMER')", recipients.getFirst());
        db.update("update conversations set email=?", recipients.getFirst());
        new Events(db, recipients).record(new Change("c"));

        var smtp = new JavaMailSenderImpl();
        smtp.setHost("127.0.0.1");
        smtp.setPort(1);
        smtp.getJavaMailProperties().setProperty("mail.smtp.from", "support@example.test");
        var failed = new OutboxDelivery(db, "127.0.0.1:1", Optional.of(smtp), recipients);
        try {
            failed.publish();
            failed.mail();
            assertEquals(1, db.queryForObject("select count(*) from outbox where published_at is null and attempts=1 and mail_due is not null and mailed_at is null", Integer.class));
        } finally {
            failed.close();
        }

        try (var kafka = new KafkaContainer("apache/kafka:4.2.0").withEnv("KAFKA_HEAP_OPTS", "-Xms128m -Xmx256m");
             var capture = new GenericContainer<>("axllent/mailpit:v1.27.8").withExposedPorts(1025, 8025)) {
            kafka.start();
            capture.start();
            smtp.setHost(capture.getHost());
            smtp.setPort(capture.getMappedPort(1025));
            db.update("update outbox set due=0,mail_due=0");
            var worker = new OutboxDelivery(db, kafka.getBootstrapServers(), Optional.of(smtp), recipients);
            try (var consumer = new KafkaConsumer<String,String>(Map.of(
                    "bootstrap.servers", kafka.getBootstrapServers(), "auto.offset.reset","earliest",
                    "group.id",UUID.randomUUID().toString()), new StringDeserializer(), new StringDeserializer())) {
                consumer.subscribe(List.of("resolve.chat","resolve.chat.dlt"));
                String id = db.queryForObject("select id from outbox", String.class);
                db.update("insert into outbox(id,chat,created,seq,content,dead_letter) values('dead','c',2,2,'event',true)");
                worker.mail();
                assertNotNull(db.queryForObject("select mailed_at from outbox where id=?", Long.class, id));
                var endpoint = URI.create("http://" + capture.getHost() + ":" + capture.getMappedPort(8025) + "/api/v1/messages");
                try (var http = HttpClient.newHttpClient()) {
                    var messages = http.send(HttpRequest.newBuilder(endpoint).GET().build(),HttpResponse.BodyHandlers.ofString());
                    assertEquals(200, messages.statusCode());
                    assertTrue(messages.body().contains(recipients.getFirst()));
                    assertTrue(messages.body().contains("ResolveAI support update"));
                }
                Set<String> delivered = new HashSet<>();
                long deadline = System.nanoTime() + Duration.ofSeconds(45).toNanos();
                while (delivered.size() < 2 && System.nanoTime() < deadline) {
                    worker.publish();
                    for (var message : consumer.poll(Duration.ofSeconds(1))) {
                        assertEquals("c", message.key());
                        assertTrue(message.value().contains(message.topic().endsWith(".dlt") ? "dead" : id));
                        assertFalse(message.value().contains(recipients.getFirst()));
                        delivered.add(message.topic());
                    }
                }
                assertEquals(Set.of("resolve.chat","resolve.chat.dlt"), delivered);
                assertEquals(2, db.queryForObject("select count(*) from outbox where published_at is not null", Integer.class));
            } finally {
                worker.close();
            }
        }
    }

    @Test
    void redisLimitIsSharedByMultipleApiInstancesAndFallsBackWhenOffline() {
        try (var redis = new GenericContainer<>("redis:7-alpine").withExposedPorts(6379)) {
            redis.start();
            String url = "redis://" + redis.getHost() + ":" + redis.getMappedPort(6379);
            var first = new RateLimit(url, 1);
            var second = new RateLimit(url, 1);
            try {
                assertTrue(first.allow("same", 60000));
                assertFalse(second.allow("same", 60001));
                assertTrue(second.allow("same", 120000));
                redis.stop();
                assertTrue(first.allow("new", 120001));
                assertFalse(first.allow("new", 120002));
            } finally {
                first.close();
                second.close();
            }
        }
    }
}
