package ai.resolve;

import java.util.*;
import java.time.*;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
record Desk(JdbcTemplate db) implements Escalation {
    public void open(String chat,Intent i,String reason,boolean confirmed){
        boolean urgent=Set.of("RISK","SUPERVISOR_REQUIRED","DAMAGE").contains(reason);
        String action=switch(reason){
            case "DAMAGE" -> "Check damage and package photos";
            case "RISK" -> "Verify identity before account changes";
            case "WEAK_EVIDENCE" -> "Check current support policy";
            case "TOOL_FAILURE" -> "Reconcile order and payment history before retrying";
            default -> confirmed ? "Verify payment and review approval" : "Review conversation and reply";
        };
        String summary=i.code()+(i.orderId()==null?"":" • Reported order #"+i.orderId())+
            (confirmed?" • Customer confirmed INR "+i.amount():"")+" • "+i.sentiment()+" • "+action;
        Instant now=Instant.now();
        db.update("""
            insert into tickets(id,chat,priority,summary,reason,due,response_due,status,order_id,amount)
            values(?,?,?,?,?,?,?,'OPEN',?,?)
            """,UUID.randomUUID().toString(),chat,urgent?"HIGH":"NORMAL",summary,reason,
            now.plusSeconds(urgent?900:3600).toEpochMilli(),now.plusSeconds(urgent?300:900).toEpochMilli(),
            i.orderId(),confirmed?i.amount():null);
        db.update("update conversations set owner='QUEUE' where id=?",chat);
    }

    // Count only an actual staff reply, never an automated claim or assignment notice.
    @EventListener
    public void response(Change change){
        db.update("""
                update tickets set first_response_at=?
                where chat=? and status='CLAIMED' and first_response_at is null
                  and exists (select 1 from messages m where m.chat=? and m.sender='AGENT'
                    and m.client_id is not null and m.seq=(select max(seq) from messages where chat=?))
                """,System.currentTimeMillis(),change.chat(),change.chat(),change.chat());
    }
}
