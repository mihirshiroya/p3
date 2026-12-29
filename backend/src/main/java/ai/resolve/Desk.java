package ai.resolve;

import java.util.*;
import java.time.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
record Desk(JdbcTemplate db) implements Escalation {
    public void open(String chat,Intent i,String reason,boolean confirmed){
        boolean urgent=Set.of("RISK","SUPERVISOR_REQUIRED","DAMAGE").contains(reason);
        String summary=i.code()+(i.orderId()==null?"":" • Order #"+i.orderId())+
            (confirmed?" • Customer confirmed INR "+i.amount():"")+" • "+i.sentiment()+
            (confirmed?" • Verify payment and review approval":" • Review history and evidence, then reply");
        db.update("insert into tickets values(?,?,?,?,?,null,?,'OPEN',?,?)",
            UUID.randomUUID().toString(),chat,urgent?"HIGH":"NORMAL",summary,reason,
            Instant.now().plusSeconds(urgent?900:3600).toEpochMilli(),i.orderId(),confirmed?i.amount():null);
        db.update("update conversations set owner='QUEUE' where id=?",chat);
    }
}
