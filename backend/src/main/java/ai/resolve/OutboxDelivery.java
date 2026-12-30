package ai.resolve;

import jakarta.annotation.PreDestroy;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.*;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
class OutboxDelivery {
    record Event(String id, String chat, int seq, int attempts, boolean dead) {}
    private final JdbcTemplate db;
    private final String brokers;
    private final Optional<JavaMailSender> mailer;
    private final List<String> recipients;
    private KafkaProducer<String, String> producer;
    private long resume;
    private int failures;

    OutboxDelivery(JdbcTemplate db, @Value("${resolve.kafka:}") String brokers,
                   Optional<JavaMailSender> mailer, @Value("${resolve.mail.recipients:}") List<String> recipients) {
        this.db = db;
        this.brokers = brokers;
        this.mailer = mailer;
        this.recipients = recipients;
    }

    @Scheduled(fixedDelay = 1000)
    void publish() {
        long now = System.currentTimeMillis();
        if (brokers.isBlank() || now < resume) return;
        var pending = db.query("""
                select id,chat,seq,attempts,dead_letter from outbox
                where published_at is null and due<=? order by created limit 50
                """, (rs,i) -> new Event(rs.getString(1),rs.getString(2),rs.getInt(3),rs.getInt(4),rs.getBoolean(5)), now);
        for (Event event : pending) {
            if (db.update("update outbox set due=? where id=? and published_at is null and due<=?",
                    System.currentTimeMillis() + 30000, event.id(), now) != 1) continue;
            try {
                send(event);
            } catch (Exception ex) {
                var cause = ex instanceof ExecutionException ? ex.getCause() : ex;
                boolean dead = event.dead() || cause instanceof RecordTooLargeException;
                long delay = Math.min(60000, 1000L << Math.min(event.attempts(), 6));
                db.update("update outbox set due=?,attempts=attempts+1,dead_letter=? where id=?",
                        System.currentTimeMillis() + delay, dead, event.id());
                if (++failures >= 3) resume = System.currentTimeMillis() + 30000;
                if (ex instanceof InterruptedException) Thread.currentThread().interrupt();
                return;
            }
            failures = 0;
            db.update("update outbox set published_at=? where id=?", System.currentTimeMillis(), event.id());
        }
    }

    void send(Event event) throws Exception {
        if (producer == null) {
            producer = new KafkaProducer<>(Map.of("bootstrap.servers", brokers, "acks", "all",
                    "max.block.ms", 1500, "request.timeout.ms", 1500, "delivery.timeout.ms", 3500),
                    new StringSerializer(), new StringSerializer());
        }
        String topic = event.dead() ? "resolve.chat.dlt" : "resolve.chat";
        String body = "{\"id\":\"" + event.id() + "\",\"chat\":\"" + event.chat() + "\",\"seq\":" + event.seq() + "}";
        producer.send(new ProducerRecord<>(topic, event.chat(), body)).get(4, TimeUnit.SECONDS);
    }

    @Scheduled(fixedDelay = 5000)
    void mail() {
        if (mailer.isEmpty() || recipients.isEmpty()) return;
        long now = System.currentTimeMillis();
        var rows = new org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate(db).query("""
                select o.id,c.email from outbox o join conversations c on c.id=o.chat
                where o.mail_due<=:now and c.email in (:allowed) order by o.mail_due limit 10
                """, Map.of("now", now, "allowed", recipients),
                (rs,i) -> Map.entry(rs.getString(1),rs.getString(2)));
        for (var row : rows) {
            if (db.update("update outbox set mail_due=? where id=? and mail_due<=?", System.currentTimeMillis()+60000, row.getKey(), now) != 1)
                continue;
            var message = new SimpleMailMessage();
            message.setTo(row.getValue());
            message.setSubject("ResolveAI support update");
            message.setText("Your support conversation has changed. Sign in to review the update.");
            try {
                mailer.get().send(message);
                db.update("update outbox set mail_due=null,mailed_at=? where id=?", System.currentTimeMillis(), row.getKey());
            } catch (org.springframework.mail.MailException temporary) {
                return; // Leave the lease to expire. Do not log the recipient.
            }
        }
    }

    @PreDestroy
    void close() {
        if (producer != null) producer.close(Duration.ofSeconds(2));
    }
}
