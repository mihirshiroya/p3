package ai.resolve;

import java.time.Instant;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.web.socket.*;
import org.springframework.web.socket.config.annotation.*;
import org.springframework.web.socket.handler.TextWebSocketHandler;

@Configuration
@EnableWebSocket
class Live extends TextWebSocketHandler implements WebSocketConfigurer {
    private final JwtDecoder decoder;
    private final JdbcTemplate db;
    private final ConcurrentHashMap<WebSocketSession,Instant> staff=new ConcurrentHashMap<>();

    Live(JwtDecoder decoder,JdbcTemplate db){this.decoder=decoder; this.db=db;}
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry){
        registry.addHandler(this,"/api/v1/live");
    }
    protected void handleTextMessage(WebSocketSession session,TextMessage text) throws Exception {
        var jwt=decoder.decode(text.getPayload());
        if(db.queryForList("select email from users where email=? and role in ('AGENT','SUPERVISOR','ADMIN')",jwt.getSubject()).isEmpty())
            session.close(CloseStatus.POLICY_VIOLATION);
        else staff.put(session,jwt.getExpiresAt());
    }
    public void afterConnectionClosed(WebSocketSession session,CloseStatus status){staff.remove(session);}
    @TransactionalEventListener void broadcast(Change change){
        staff.forEach((session,expiry)->{
            synchronized(session){
                try {
                    if(expiry.isBefore(Instant.now())) session.close();
                    else session.sendMessage(new TextMessage("refresh"));
                } catch(Exception disconnected){staff.remove(session);}
            }
        });
    }
}
