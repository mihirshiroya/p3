package ai.resolve;

import java.util.*;
import java.util.concurrent.*;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import static org.springframework.http.HttpStatus.*;

record Change(String chat) {}
record Reply(String content,String confirmation) {
    Reply(String content){this(content,null);}
}
interface Assistant {
    Reply respond(String id,String email,String content);
}

@RestController
@RequestMapping("/api/v1/conversations")
class Chat {
    private final JdbcTemplate db;
    private final Assistant assistant;
    private final ApplicationEventPublisher events;
    private final Map<String,String> subscriptions=new ConcurrentHashMap<>();
    private final Map<String,SseEmitter> streams=new ConcurrentHashMap<>();

    Chat(JdbcTemplate db,Optional<Assistant> assistant,ApplicationEventPublisher events){
        this.db=db;
        this.assistant=assistant.orElse((id,email,text)->new Reply("How can I help with your order?"));
        this.events=events;
    }

    record Conversation(String id){}
    record Message(String sender,int seq,String content,String confirmation){}
    record Send(String clientMessageId,String content){}
    record Access(String email,String owner){}

    @PostMapping Conversation create(Authentication user){
        String id=UUID.randomUUID().toString();
        db.update("insert into conversations(id,email,created) values(?,?,?)",id,user.getName(),System.currentTimeMillis());
        return new Conversation(id);
    }
    @GetMapping List<Conversation> list(Authentication user){
        return db.query("select id from conversations where email=? order by created desc",
            (rs,i)->new Conversation(rs.getString(1)),user.getName());
    }

    private Access access(String id,Authentication user,boolean lock){
        return db.query("select email,owner from conversations where id=?"+(lock?" for update":""),
            (rs,i)->new Access(rs.getString(1),rs.getString(2)),id).stream()
            .filter(a->a.email().equals(user.getName()) || (a.owner()!=null && user.getAuthorities().stream()
                .anyMatch(r->Set.of("ROLE_AGENT","ROLE_SUPERVISOR","ROLE_ADMIN").contains(r.getAuthority()))))
            .findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }

    @GetMapping("/{id}") Map<String,Object> read(@PathVariable String id,Authentication user){
        access(id,user,false);
        return Map.of("id",id,"messages",db.query("select * from messages where chat=? order by seq",
            (rs,i)->new Message(rs.getString("sender"),rs.getInt("seq"),rs.getString("content"),rs.getString("confirmation")),id));
    }

    @Transactional
    @PostMapping("/{id}/messages")
    void send(@PathVariable String id,@RequestBody Send in,Authentication user){
        var a=access(id,user,true);
        boolean customer=a.email().equals(user.getName());
        if(!customer && !user.getName().equals(a.owner())) throw new ResponseStatusException(FORBIDDEN);
        if(in.clientMessageId()==null || in.clientMessageId().isBlank() || in.clientMessageId().length()>128 ||
           in.content()==null || in.content().isBlank() || in.content().length()>4000) throw new ResponseStatusException(BAD_REQUEST);
        if(!db.queryForList("select seq from messages where chat=? and client_id=?",id,in.clientMessageId()).isEmpty()) return;
        int seq=db.queryForObject("select count(*) from messages where chat=?",Integer.class,id)+1;
        db.update("insert into messages values(?,?,?,?,?,null)",id,seq,customer?"CUSTOMER":"AGENT",in.content(),in.clientMessageId());
        if(customer && a.owner()==null){
            var reply=assistant.respond(id,a.email(),in.content());
            db.update("insert into messages values(?,?,?,?,null,?)",id,seq+1,"AI",reply.content(),reply.confirmation());
        }
        events.publishEvent(new Change(id));
    }

    @GetMapping("/{id}/stream")
    SseEmitter stream(@PathVariable String id,Authentication user) throws java.io.IOException {
        access(id,user,false);
        var stream=new SseEmitter(60000L);
        String key=UUID.randomUUID().toString();
        subscriptions.put(key,id);
        streams.put(key,stream);
        stream.onCompletion(()->{streams.remove(key); subscriptions.remove(key);});
        stream.send("refresh");
        return stream;
    }

    @TransactionalEventListener void notifyClients(Change change){
        streams.forEach((key,stream)->{
            if(change.chat().equals(subscriptions.get(key))){
                try {stream.send("refresh");} catch(Exception ignored){streams.remove(key);}
            }
        });
    }
}
