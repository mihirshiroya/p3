package ai.resolve;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1")
@Transactional
class Tickets {
    private final JdbcTemplate db;
    private final Orders orders;
    private final Policy policy;
    private final ApplicationEventPublisher events;

    Tickets(JdbcTemplate db,Orders orders,Policy policy,ApplicationEventPublisher events){
        this.db=db; this.orders=orders; this.policy=policy; this.events=events;
    }

    record Ticket(String id,String conversationId,String email,String priority,String summary,String reason,
                  String assignee,Instant due,String status,String orderId,BigDecimal amount,String approvalId,
                  Instant responseDue,Instant firstResponseAt,List<String> tags){}
    private List<Ticket> active(String filter,Object... args){
        return db.query("""
            select t.*,c.email from tickets t join conversations c on t.chat=c.id
            where t.status in ('OPEN','CLAIMED')
            """+filter,(r,n)->new Ticket(r.getString("id"),r.getString("chat"),r.getString("email"),
                r.getString("priority"),r.getString("summary"),r.getString("reason"),r.getString("assignee"),
                Instant.ofEpochMilli(r.getLong("due")),r.getString("status"),r.getString("order_id"),
                r.getBigDecimal("amount"),r.getBigDecimal("amount")==null?null:r.getString("id"),
                Instant.ofEpochMilli(r.getLong("response_due")),
                Optional.ofNullable(r.getObject("first_response_at",Long.class)).map(Instant::ofEpochMilli).orElse(null),
                r.getString("tags").isBlank()?List.of():List.of(r.getString("tags").split(","))),args);
    }
    @GetMapping("/tickets") List<Ticket> list(){return active("order by t.priority,t.due");}
    private Ticket lock(String id,String actor){
        // Take the conversation lock first, as in Chat.send, to serialize replies with reassignment.
        db.queryForList("select id from conversations where id=(select chat from tickets where id=?) for update",id);
        Ticket t=active("and t.id=? for update",id).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
        if(t.email().equals(actor)) throw new ResponseStatusException(FORBIDDEN);
        return t;
    }
    @GetMapping("/tickets/staff")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN')")
    List<String> staff(){
        return db.queryForList("select email from users where role in ('AGENT','SUPERVISOR','ADMIN') order by email",String.class);
    }

    record Assignment(String email){}
    @PostMapping("/tickets/{id}/reassign")
    @org.springframework.security.access.prepost.PreAuthorize("hasAnyRole('SUPERVISOR','ADMIN')")
    void reassign(@PathVariable String id,@RequestBody Assignment input,Authentication user){
        Ticket t=lock(id,user.getName());
        String email=input.email();
        if(email==null || email.equals(t.email()) || email.equals(t.assignee()) ||
            db.queryForList("select email from users where email=? and role in ('AGENT','SUPERVISOR','ADMIN') for update",email).isEmpty())
            throw new ResponseStatusException(BAD_REQUEST);
        db.update("update tickets set status='CLAIMED',assignee=? where id=?",email,id);
        db.update("update conversations set owner=? where id=?",email,t.conversationId());
        notice(t,"A specialist has been assigned to your request.","REASSIGN");
    }

    @PostMapping("/tickets/{id}/{operation:claim|release|resolve}")
    void act(@PathVariable String id,@PathVariable String operation,Authentication user){
        String actor=user.getName();
        Ticket t=lock(id,actor);
        boolean claim=operation.equals("claim");
        if(claim?t.assignee()!=null:!actor.equals(t.assignee()) || t.approvalId()!=null)
            throw new ResponseStatusException(CONFLICT);
        db.update("update tickets set status=?,assignee=? where id=?",claim?"CLAIMED":"CLOSED",actor,id);
        db.update("update conversations set owner=? where id=?",claim?actor:null,t.conversationId());
        if(!claim) db.update("update tickets set closed_at=? where id=?",System.currentTimeMillis(),id);
        notice(t,claim?"A specialist has joined.":operation.equals("release")?"AI support has resumed.":"Your case is resolved.",operation);
    }
    private void notice(Ticket t,String message,String action){
        String chat=t.conversationId();
        db.update("insert into messages select ?,count(*)+1,'AGENT',?,null,null from messages where chat=?",chat,message,chat);
        db.update("insert into audit_log(chat,action,reason) values(?,?,?)",chat,action,t.reason());
        events.publishEvent(new Change(chat));
    }

    record Vote(String decision,String reason){}
    @PostMapping("/approvals/{id}/decision")
    void vote(@PathVariable String id,@RequestBody Vote vote,Authentication user){
        String actor=user.getName();
        Ticket t=lock(id,actor);
        if(t.amount()==null || vote.decision()==null || vote.reason()==null || vote.reason().isBlank() || vote.reason().length()>1000 ||
            !List.of("APPROVE","REJECT").contains(vote.decision())) throw new ResponseStatusException(BAD_REQUEST);
        int votes=db.queryForObject("select count(*) from approvals where ticket=?",Integer.class,id);
        boolean high=t.reason().equals("SUPERVISOR_REQUIRED") || t.amount().compareTo(policy.current().supervisorLimit())>0;
        if(high && votes>0 && user.getAuthorities().stream().noneMatch(r->r.getAuthority().equals("ROLE_SUPERVISOR")))
            throw new ResponseStatusException(FORBIDDEN);
        if(!db.queryForList("select ticket from approvals where ticket=? and reviewer=?",id,actor).isEmpty())
            throw new ResponseStatusException(CONFLICT);
        db.update("insert into approvals values(?,?,?,?)",id,actor,vote.decision(),vote.reason());
        boolean approve=vote.decision().equals("APPROVE");
        if(approve && high && votes==0){
            notice(t,"First review complete. Waiting for a different supervisor.","FIRST_APPROVAL");
            return;
        }
        String result=approve?orders.execute(t.email(),t.orderId(),"REFUND",t.amount(),null,id,true):"Refund declined. "+vote.reason();
        db.update("update tickets set amount=null where id=?",id);
        notice(t,result,vote.decision());
    }
    record Tags(List<String> tags){}
    record Canned(String id,String content){}
    private Ticket mine(String id,String actor){
        var ticket=lock(id,actor);
        if(!actor.equals(ticket.assignee())) throw new ResponseStatusException(FORBIDDEN);
        return ticket;
    }

    @PutMapping("/tickets/{id}/tags")
    void tags(@PathVariable String id,@RequestBody Tags body,Authentication user){
        mine(id,user.getName());
        var tags=body.tags();
        if(tags==null || tags.size()>8 || tags.stream().anyMatch(s->s==null || s.isBlank()
                || s.length()>32 || s.contains(",") || s.chars().anyMatch(Character::isISOControl)))
            throw new ResponseStatusException(BAD_REQUEST);
        db.update("update tickets set tags=? where id=?",String.join(",",tags.stream().map(String::strip).distinct().toList()),id);
    }

    @PostMapping("/tickets/{id}/correction")
    void correction(@PathVariable String id,@RequestBody Vote vote,Authentication user){
        var ticket=mine(id,user.getName());
        if(vote.decision()==null || !Set.of("RESOLVE","CLARIFY","ESCALATE","OUT_OF_SCOPE").contains(vote.decision()) ||
            vote.reason()==null || vote.reason().isBlank() || vote.reason().length()>1000)
            throw new ResponseStatusException(BAD_REQUEST);
        db.update("insert into corrections(id,ticket,staff,decision,reason) values(?,?,?,?,?)",
            UUID.randomUUID().toString(),id,user.getName(),vote.decision(),vote.reason());
        db.update("insert into audit_log(chat,action,reason) values(?,?,?)",ticket.conversationId(),"CORRECTION",vote.decision());
    }

    @GetMapping("/tickets/replies")
    List<Canned> replies(Authentication actor){
        return db.query("select id,content from canned_replies where staff=? order by content",
            (rs,i)->new Canned(rs.getString(1),rs.getString(2)),actor.getName());
    }

    @PostMapping("/tickets/replies")
    Canned save(@RequestBody Canned body,Authentication actor){
        if(body.content()==null || body.content().isBlank() || body.content().length()>2000)
            throw new ResponseStatusException(BAD_REQUEST);
        var reply=new Canned(UUID.randomUUID().toString(),body.content().strip());
        db.update("insert into canned_replies(id,staff,content) values(?,?,?)",reply.id(),actor.getName(),reply.content());
        return reply;
    }

    @DeleteMapping("/tickets/replies/{id}")
    void delete(@PathVariable String id,Authentication actor){
        if(db.update("delete from canned_replies where id=? and staff=?",id,actor.getName())!=1)
            throw new ResponseStatusException(NOT_FOUND);
    }
}
