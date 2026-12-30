package ai.resolve;

import java.util.*;
import org.apache.kafka.common.errors.RecordTooLargeException;
import org.junit.jupiter.api.*;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;

import static org.junit.jupiter.api.Assertions.*;

class EventsTest {
    JdbcTemplate db;
    Events events;
    TransactionTemplate tx;
    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var scripts = new ResourceDatabasePopulator();
        for (var name : List.of("V2__accounts","V3__chat","V4__orders","V12__events"))
            scripts.addScript(new ClassPathResource("db/migration/" + name + ".sql"));
        scripts.execute(ds);
        db = new JdbcTemplate(ds);
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        db.update("insert into users(email,password_hash,role) values('alice','unused','CUSTOMER')");
        db.update("insert into conversations(id,email,owner) values('c','alice','QUEUE')");
        db.update("insert into messages(chat,seq,sender,content) values('c',1,'CUSTOMER','unverified')");
        db.update("insert into orders values('alice','1001','PROCESSING','private')");
        events = new Events(db, List.of());
    }

    @Test void projectionsShareTransactionAndExcludeUntrustedContent() {
        tx.executeWithoutResult(status -> {
            events.record(new Change("c"));
            status.setRollbackOnly();
        });
        assertTrue(events.notifications(() -> "alice").isEmpty());
        assertTrue(events.memory(() -> "alice").isEmpty());
        events.record(new Change("c"));
        assertEquals(1, events.notifications(() -> "alice").size());
        assertTrue(events.notifications(() -> "bob").isEmpty());
        assertTrue(events.memory(() -> "bob").isEmpty());
        var summary = events.memory(() -> "alice").getFirst().summary();
        assertTrue(summary.contains("1001 PROCESSING"));
        assertFalse(summary.contains("unverified"));
        assertFalse(summary.contains("private"));
        assertNull(db.queryForObject("select mail_due from outbox", Long.class));
    }

    @Test void brokerFailureRetainsEventForSameIdRetryAndQuarantinesOversize() {
        events.record(new Change("c"));
        String id = events.notifications(() -> "alice").getFirst().id();
        var worker = new OutboxDelivery(db, "unused", Optional.empty(), List.of()) {
            @Override void send(Event event) {
                assertEquals(id, event.id());
                if (event.attempts() == 0) throw new IllegalStateException("offline");
                if (event.attempts() == 1) throw new RecordTooLargeException("oversize");
                assertTrue(event.dead());
            }
        };
        worker.publish();
        assertNull(db.queryForObject("select published_at from outbox", Long.class));
        db.update("update outbox set due=0");
        worker.publish();
        assertTrue(db.queryForObject("select dead_letter from outbox", Boolean.class));
        db.update("update outbox set due=0");
        worker.publish();
        assertNotNull(db.queryForObject("select published_at from outbox", Long.class));
    }

    @Test void offlineLimitIsPerUserAndResetsEachMinute() {
        var limiter = new RateLimit("", 1);
        assertTrue(limiter.allow("a", 5000));
        assertFalse(limiter.allow("a", 59000));
        assertTrue(limiter.allow("b", 59000));
        assertTrue(limiter.allow("a", 60000));
    }

    @Test void deactivatedRecipientsCannotStarveTheNextEligibleMessage() {
        for (int i=0; i<12; i++)
            db.update("insert into outbox(id,chat,seq,created,content,mail_due) values(?,'c',?,0,'old',0)", "old-"+i, i);
        db.update("insert into users values('bob@example.test','unused','CUSTOMER')");
        db.update("insert into conversations(id,email,owner) values('d','bob@example.test','QUEUE')");
        db.update("insert into outbox(id,chat,seq,created,content,mail_due) values('new','d',1,0,'new',1)");
        var sent = new ArrayList<String>();
        var smtp = new org.springframework.mail.javamail.JavaMailSenderImpl() {
            @Override public void send(org.springframework.mail.SimpleMailMessage... messages) {
                for (var message : messages) sent.addAll(Arrays.asList(message.getTo()));
            }
        };
        var worker = new OutboxDelivery(db,"",Optional.of(smtp),List.of("bob@example.test"));
        worker.mail();
        worker.mail();
        assertEquals(List.of("bob@example.test"), sent);
        assertEquals(12,db.queryForObject("select count(*) from outbox where mail_due is not null",Integer.class));
    }
}
