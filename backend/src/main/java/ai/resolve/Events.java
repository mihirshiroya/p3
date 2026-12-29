package ai.resolve;

import java.security.Principal;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@EnableScheduling
class Events {
    record Notice(String id, String chat, String content, long created) {}
    record Memory(String chat, String summary, long updated) {}

    private final JdbcTemplate db;
    private final List<String> recipients;

    Events(JdbcTemplate db, @Value("${resolve.mail.recipients:}") List<String> recipients) {
        this.db = db;
        this.recipients = recipients;
    }

    @GetMapping("/notifications")
    List<Notice> notifications(Principal user) {
        return db.query("""
                select o.id,o.chat,o.content,o.created from outbox o
                join conversations c on c.id=o.chat where c.email=? order by o.created desc limit 50
                """, (rs, i) -> new Notice(rs.getString(1), rs.getString(2), rs.getString(3), rs.getLong(4)),
                user.getName());
    }

    @GetMapping("/memory")
    List<Memory> memory(Principal user) {
        return db.query("""
                select m.chat,m.summary,m.updated from memory m
                join conversations c on c.id=m.chat where c.email=? order by m.updated desc limit 20
                """, (rs, i) -> new Memory(rs.getString(1), rs.getString(2), rs.getLong(3)), user.getName());
    }

    // A synchronous listener joins the originating transaction, so a rollback keeps all projections consistent.
    @EventListener
    @Transactional
    public void record(Change event) {
        String id = event.chat();
        var customer = db.queryForObject("select email from conversations where id=? for update", String.class, id);
        var owner = db.queryForObject("select owner from conversations where id=?", String.class, id);
        var senders = db.queryForList("select sender from messages where chat=? order by seq desc limit 1", String.class, id);
        var seq = db.queryForObject("select coalesce(max(seq),0) from messages where chat=?", Integer.class, id);
        var sender = senders.isEmpty() ? "SYSTEM" : senders.getFirst();
        var summary = seq + " messages. Last update from " + switch (sender) {
            case "CUSTOMER" -> "you";
            case "AI" -> "the assistant";
            case "AGENT" -> "an agent";
            default -> "support";
        } + ". " + (owner == null ? "Assistant available." : owner.equals("QUEUE") ? "Waiting for an agent." : "Agent assigned.");
        // Only persist verified order facts. User text and generated claims never become trusted memory.
        var orders = db.query("select id,status from orders where customer=? order by id limit 3",
                (rs, i) -> "#" + rs.getString(1) + " " + rs.getString(2), customer);
        var facts = orders.isEmpty() ? summary : summary + " Orders at this update: " + String.join(", ", orders);
        long now = System.currentTimeMillis();
        db.update("delete from memory where chat=?", id);
        db.update("insert into memory(chat,summary,updated) values(?,?,?)", id, facts, now);
        boolean mail = recipients.contains(customer) && (owner != null || sender.equals("AGENT"));
        db.update("insert into outbox(id,chat,seq,created,content,mail_due) values(?,?,?,?,?,?)",
                UUID.randomUUID().toString(), id, seq, now, summary, mail ? now : null);
    }
}
