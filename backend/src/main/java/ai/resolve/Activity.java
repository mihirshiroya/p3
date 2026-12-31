package ai.resolve;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

@RestController
record Activity(JdbcTemplate db) {
    record Trend(long start, int[] decisions, int[] handoffs) {}

    @GetMapping("/api/v1/analytics/activity")
    Trend trend() {
        var end=LocalDateTime.now(ZoneOffset.UTC).withMinute(0).withSecond(0).withNano(0).plusHours(1);
        var start=end.minusHours(48);
        int[] decisions=new int[48], handoffs=new int[48];
        db.query("""
            select recorded,action from audit_log
            where recorded>=? and recorded<? and action in ('RESOLVE','CLARIFY','ESCALATE','OUT_OF_SCOPE','CONFIRM')
            """,rs->{
                int slot=(int)Duration.between(start,rs.getObject(1,LocalDateTime.class)).toHours();
                decisions[slot]++;
                if("ESCALATE".equals(rs.getString(2))) handoffs[slot]++;
            },start,end);
        return new Trend(start.toInstant(ZoneOffset.UTC).toEpochMilli(),decisions,handoffs);
    }
}
