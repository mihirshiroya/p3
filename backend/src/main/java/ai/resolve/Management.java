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
    record Feedback(int rating,Boolean thumbsUp){}
    @GetMapping("/admin/users") List<User> users(){
        return db.query("select email,role from users order by email",(rs,i)->new User(rs.getString(1),rs.getString(2)));
    }
    @PutMapping("/admin/users") void update(@RequestBody User user,Principal actor){
        if(user.role()==null || actor.getName().equals(user.email()) || !Set.of("ADMIN","SUPERVISOR","AGENT","CUSTOMER").contains(user.role()))
            throw new ResponseStatusException(BAD_REQUEST);
        if(db.update("update users set role=? where email=?",user.role(),user.email())!=1)
            throw new ResponseStatusException(NOT_FOUND);
    }
    @PostMapping("/conversations/{id}/feedback") void rate(@PathVariable String id,@RequestBody Feedback vote,Principal actor){
        if(vote.rating()<1 || vote.rating()>5) throw new ResponseStatusException(BAD_REQUEST);
        try {
            if(db.update("insert into feedback(chat,rating,thumbs_up) select id,?,? from conversations where id=? and email=?",vote.rating(),vote.thumbsUp(),id,actor.getName())!=1)
                throw new ResponseStatusException(NOT_FOUND);
        }catch(org.springframework.dao.DuplicateKeyException e){throw new ResponseStatusException(CONFLICT);}
    }
    @GetMapping("/analytics/summary") Map<String,Number> stats(){
        Map<String,Number> values=new LinkedHashMap<>();
        db.query("select action,count(*) from audit_log group by action",rs->{values.put(rs.getString(1),rs.getLong(2));});
        values.put("SLA overdue",db.queryForObject("select count(*) from tickets where due<? and status<>'CLOSED'",Long.class,System.currentTimeMillis()));
        values.put("CSAT",db.queryForObject("select coalesce(avg(rating),0) from feedback",Double.class));
        values.put("Thumbs up",db.queryForObject("select count(*) from feedback where thumbs_up=true",Long.class));
        values.put("Thumbs down",db.queryForObject("select count(*) from feedback where thumbs_up=false",Long.class));
        values.put("First response overdue",db.queryForObject(
            "select count(*) from tickets where response_due<? and first_response_at is null and status<>'CLOSED'",
            Long.class,System.currentTimeMillis()));
        values.put("Mean first response (s)",db.queryForObject("""
            select coalesce(avg((first_response_at-response_due +
                case priority when 'HIGH' then 300000 else 900000 end)/1000.0),0) from tickets
            where first_response_at is not null
            """,Double.class));
        values.put("Mean decision latency (ms)",db.queryForObject("select coalesce(avg(elapsed_ms),0) from audit_log",Double.class));
        values.put("Model calls",db.queryForObject("select coalesce(sum(calls),0) from model_usage",Long.class));
        values.put("Reserved tokens",db.queryForObject("select coalesce(sum(reserved_tokens),0) from model_usage",Long.class));
        return values;
    }
}
