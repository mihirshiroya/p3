package ai.resolve;

import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT)
@Transactional
class StaffWorkflowTest {
    @Autowired JdbcTemplate db;
    @Autowired Chat chat;
    @Autowired Tickets tickets;
    @Autowired Management management;

    Authentication actor(String name,String role) {
        String email=name+"@example.org";
        db.update("insert into users(email,password_hash,role) values(?,?,?)",email,"test",role);
        return new UsernamePasswordAuthenticationToken(email,"",List.of(new SimpleGrantedAuthority("ROLE_"+role)));
    }

    @Test void takeoverReassignmentAndQuality() {
        var customer=actor("buyer","CUSTOMER");
        var first=actor("first","AGENT");
        var second=actor("second","AGENT");
        var supervisor=actor("supervisor","SUPERVISOR");
        String chatId=chat.create(customer,null).id();
        chat.send(chatId,new Chat.Send("request","I need a human agent"),customer);
        var ticket=tickets.list().stream().filter(t->t.conversationId().equals(chatId)).findFirst().orElseThrow();
        assertTrue(ticket.responseDue().isBefore(ticket.due()));
        String id=ticket.id();
        tickets.act(id,"claim",first);
        assertThrows(ResponseStatusException.class,()->tickets.act(id,"claim",second));
        try {
            SecurityContextHolder.getContext().setAuthentication(supervisor);
            assertTrue(tickets.staff().contains(second.getName()));
            tickets.reassign(id,new Tickets.Assignment(second.getName()),supervisor);
        } finally {
            SecurityContextHolder.clearContext();
        }
        assertThrows(ResponseStatusException.class,()->chat.send(chatId,new Chat.Send("stale","Hello"),first));
        assertNull(db.queryForObject("select first_response_at from tickets where id=?",Long.class,id));
        var reply=tickets.save(new Tickets.Canned(null,"Can you share the order ID?"),second);
        assertTrue(tickets.replies(first).isEmpty());
        chat.send(chatId,new Chat.Send("answer",reply.content()),second);
        tickets.tags(id,new Tickets.Tags(List.of("return","urgent")),second);
        tickets.correction(id,new Tickets.Vote("ESCALATE","Customer requested a human"),second);
        var updated=tickets.list().stream().filter(t->t.id().equals(id)).findFirst().orElseThrow();
        assertNotNull(updated.firstResponseAt());
        assertEquals(List.of("return","urgent"),updated.tags());
        tickets.act(id,"resolve",second);
        management.rate(chatId,new Management.Feedback(5,true),customer);
        assertTrue(management.stats().get("Thumbs up").intValue()>=1);
    }
}
