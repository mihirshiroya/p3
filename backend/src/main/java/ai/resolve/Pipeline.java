package ai.resolve;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

interface Escalation {
    void open(String chat,Intent intent,String reason,boolean confirmed);
}

@Service
record Pipeline(JdbcTemplate db,Classifier classifier,Policy policy,Knowledge knowledge,
                Orders orders,Optional<Escalation> desk) implements Assistant {

    public Reply respond(String id,String email,String text){
        long started=System.nanoTime();
        boolean confirming=text.startsWith("CONFIRM ");
        String key=confirming?text.substring(8):UUID.randomUUID().toString();
        int attempts=db.queryForObject("select attempts from conversations where id=?",Integer.class,id);
        Intent intent;
        if(confirming){
            var saved=db.query("select * from proposals where chat=? and id=?",
                (rs,n)->new Intent(rs.getString("code"),rs.getString("order_id"),rs.getBigDecimal("amount"),
                    rs.getString("address"),false,false,"NEUTRAL"),id,key);
            if(saved.isEmpty()) return new Reply("This confirmation is no longer active.");
            intent=saved.getFirst();
        } else {
            if(attempts>0) text=classifier.clarify(db.queryForObject("select context_text from conversations where id=?",String.class,id),text);
            intent=classifier.classify(id,text);
        }
        db.update("delete from proposals where chat=?",id);
        var decision=policy.decide(intent,attempts,text);
        boolean clarify=decision.action().equals("CLARIFY");
        db.update("update conversations set attempts=?,context_text=? where id=?",clarify?attempts+1:0,clarify?text:null,id);
        String reason=decision.reason();
        boolean approval=Set.of("APPROVAL_REQUIRED","SUPERVISOR_REQUIRED").contains(reason);
        Reply reply=null;
        try {
            reply=switch(decision.action()){
                case "OUT_OF_SCOPE" -> new Reply("I can only help with orders and store policies. You can also ask for a person.");
                case "CLARIFY" -> new Reply("Could you provide the "+reason.substring(8).replace("orderId","order number")+"?");
                case "ESCALATE" -> approval && !confirming ? propose(id,intent,key,true) : null;
                default -> switch(intent.code()){
                    case "TRACK" -> orders.find(email,intent.orderId()).map(o->new Reply("Order #"+o.id()+" is "+o.status()+".")).orElse(null);
                    case "KNOWLEDGE" -> Optional.ofNullable(knowledge.answer(text)).map(Reply::new).orElse(null);
                    default -> confirming ? new Reply(orders.execute(email,intent.orderId(),intent.code(),intent.amount(),
                        intent.address(),key,false)) : propose(id,intent,key,false);
                };
            };
        } catch(ResponseStatusException unavailable){
            reason="TOOL_FAILURE";
        }
        if(reply==null){
            if(reason.equals("AUTO")) reason=intent.code().equals("KNOWLEDGE")?"WEAK_EVIDENCE":"TOOL_FAILURE";
            String why=reason;
            desk.ifPresent(d->d.open(id,intent,why,confirming && approval));
            reply=new Reply("A support specialist will review this conversation. You can add details here.");
        }
        db.update("insert into audit_log(chat,action,reason,version,model,prompt,elapsed_ms) values(?,?,?,?,?,?,?)",id,
            reply.confirmation()!=null?"CONFIRM":!reason.equals(decision.reason())?"ESCALATE":decision.action(),reason,decision.version(),classifier.model,Classifier.PROMPT_VERSION,(System.nanoTime()-started)/1000000);
        return reply;
    }

    private Reply propose(String chat,Intent i,String key,boolean approval){
        db.update("insert into proposals values(?,?,?,?,?,?)",key,chat,i.code(),i.orderId(),i.amount(),i.address());
        return new Reply((approval?"Staff approval required. Confirm request for ":"Policy permits this request. Confirm ")+
            i.code()+" on order #"+i.orderId()+(i.amount()==null?"":" for INR "+i.amount())+
            (i.address()==null?"":" to "+i.address())+"?",key);
    }
}
