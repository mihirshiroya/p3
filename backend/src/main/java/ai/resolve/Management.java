package ai.resolve;

import java.security.Principal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1")
record Management(JdbcTemplate db) {
    record User(String email,String role){}
    record Feedback(int rating){}
    @GetMapping("/admin/users") List<User> users(){
        return db.query("select email,role from users order by email",(rs,i)->new User(rs.getString(1),rs.getString(2)));
    }
    @PutMapping("/admin/users") void update(@RequestBody User user,Principal actor){
        if(actor.getName().equals(user.email()) || !Set.of("ADMIN","SUPERVISOR","AGENT","CUSTOMER").contains(user.role()))
            throw new ResponseStatusException(BAD_REQUEST);
        if(db.update("update users set role=? where email=?",user.role(),user.email())!=1)
            throw new ResponseStatusException(NOT_FOUND);
    }
    @PostMapping("/conversations/{id}/feedback") void rate(@PathVariable String id,@RequestBody Feedback vote,Principal actor){
        if(vote.rating()<1 || vote.rating()>5) throw new ResponseStatusException(BAD_REQUEST);
        try {
            if(db.update("insert into feedback select id,? from conversations where id=? and email=?",vote.rating(),id,actor.getName())!=1)
                throw new ResponseStatusException(NOT_FOUND);
        }catch(org.springframework.dao.DuplicateKeyException e){throw new ResponseStatusException(CONFLICT);}
    }
    @GetMapping("/analytics/summary") Map<String,Number> stats(){
        Map<String,Number> values=new LinkedHashMap<>();
        db.query("select action,count(*) from audit_log group by action",rs->{values.put(rs.getString(1),rs.getLong(2));});
        values.put("SLA overdue",db.queryForObject("select count(*) from tickets where due<? and status<>'CLOSED'",Long.class,System.currentTimeMillis()));
        values.put("CSAT",db.queryForObject("select coalesce(avg(rating),0) from feedback",Double.class));
        return values;
    }
}
