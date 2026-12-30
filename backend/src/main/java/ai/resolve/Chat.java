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

record Change(String chat,int seq,String reply) {
    Change(String chat){this(chat,0,null);}
}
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
    private final Map<String,Set<Subscription>> streams=new ConcurrentHashMap<>();
    private record Subscription(SseEmitter emitter,boolean customer,org.springframework.security.oauth2.jwt.Jwt jwt){}
    private record Fragment(int seq,String text){}

    Chat(JdbcTemplate db,Optional<Assistant> assistant,ApplicationEventPublisher events){
        this.db=db;
        this.assistant=assistant.orElse((id,email,text)->new Reply("How can I help with your order?"));
        this.events=events;
    }

    record Conversation(String id){}
    record Message(String sender,int seq,String content,String confirmation,String clientMessageId){}
    record Send(String clientMessageId,String content){}
    record Access(String email,String owner){}

    record Start(UUID clientConversationId){}

    @Transactional
    @PostMapping Conversation create(Authentication user,@RequestBody(required=false) Start start){
        String id=start!=null && start.clientConversationId()!=null
            ? start.clientConversationId().toString() : UUID.randomUUID().toString();
        // Serialize concurrent creation retries for this account, without revealing other owners.
        db.queryForList("select email from users where email=? for update",user.getName());
        var prior=db.queryForList("select email from conversations where id=?",String.class,id);
        if(!prior.isEmpty()){
            if(!prior.getFirst().equals(user.getName())) throw new ResponseStatusException(CONFLICT);
            return new Conversation(id);
        }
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
        var access=access(id,user,false);
        String owner=access.owner()==null?"AI":"QUEUE".equals(access.owner())?"QUEUE":"HUMAN";
        return Map.of("id",id,"owner",owner,"messages",db.query("select * from messages where chat=? order by seq",
            (rs,i)->new Message(rs.getString("sender"),rs.getInt("seq"),rs.getString("content"),rs.getString("confirmation"),rs.getString("client_id")),id));
    }

    @Transactional
    @PostMapping("/{id}/messages")
    void send(@PathVariable String id,@RequestBody Send in,Authentication user){
        var a=access(id,user,true);
        boolean customer=a.email().equals(user.getName());
        if(!customer && !user.getName().equals(a.owner())) throw new ResponseStatusException(FORBIDDEN);
        if(in.clientMessageId()==null || in.clientMessageId().isBlank() || in.clientMessageId().length()>128 ||
           in.content()==null || in.content().isBlank() || in.content().length()>4000) throw new ResponseStatusException(BAD_REQUEST);
        var prior=db.queryForList("select content from messages where chat=? and client_id=?",String.class,id,in.clientMessageId());
        if(!prior.isEmpty()){
            if(!prior.getFirst().equals(in.content())) throw new ResponseStatusException(CONFLICT);
            return;
        }
        int seq=db.queryForObject("select count(*) from messages where chat=?",Integer.class,id)+1;
        db.update("insert into messages values(?,?,?,?,?,null)",id,seq,customer?"CUSTOMER":"AGENT",in.content(),in.clientMessageId());
        if(customer && a.owner()==null){
            var reply=assistant.respond(id,a.email(),in.content());
            db.update("insert into messages values(?,?,?,?,null,?)",id,seq+1,"AI",reply.content(),reply.confirmation());
            events.publishEvent(new Change(id,seq+1,reply.content()));
        } else events.publishEvent(new Change(id));
    }

    @GetMapping("/{id}/stream")
    SseEmitter stream(@PathVariable String id,Authentication user) throws java.io.IOException {
        var access=access(id,user,false);
        var jwt=(org.springframework.security.oauth2.jwt.Jwt)user.getPrincipal();
        var stream=new SseEmitter(60000L);
        var subscriber=new Subscription(stream,user.getName().equals(access.email()),jwt);
        stream.onCompletion(()->remove(id,subscriber));
        stream.onTimeout(stream::complete);
        streams.compute(id,(key,list)->{
            if(list==null) list=ConcurrentHashMap.newKeySet();
            list.add(subscriber);
            return list;
        });
        stream.send("refresh");
        return stream;
    }

    private void remove(String id,Subscription subscriber){
        streams.computeIfPresent(id,(key,list)->{
            list.remove(subscriber);
            return list.isEmpty()?null:list;
        });
    }

    // Only committed customer replies carry content. Staff always reload through the access check.
    @TransactionalEventListener void notifyClients(Change change){
        for(var subscriber:streams.getOrDefault(change.chat(),Set.of())){
            Thread.startVirtualThread(()->deliver(subscriber,change));
        }
    }

    private void deliver(Subscription subscriber,Change change){
        var stream=subscriber.emitter();
        synchronized(stream){
            try {
                if(!Security.active(db,subscriber.jwt())) {
                    stream.complete();
                    return;
                }
                if(subscriber.customer() && change.reply()!=null){
                    var words=java.util.regex.Pattern.compile("\\S+\\s*|\\s+").matcher(change.reply());
                    while(words.find()){
                        stream.send(SseEmitter.event().name("token").data(new Fragment(change.seq(),words.group())));
                    }
                }
                stream.send("refresh");
            } catch(Exception closed){
                remove(change.chat(),subscriber);
                // The servlet container completes failed writes via AsyncListener.onError.
            }
        }
    }
}
