package ai.resolve;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class PolicyGuardTest {
    @Test
    void executionRechecksCurrentPolicyEvenForApprovedRequests() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("create table users(email varchar(320) primary key)");
        db.update("insert into users(email) values('alice')");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V4__orders.sql"),
                new ClassPathResource("db/migration/V5__scope.sql"),
                new ClassPathResource("db/migration/V6__policy.sql"),
                new ClassPathResource("db/migration/V16__scope_history.sql")).execute(ds);
        var scope = new ScopeRegistry(db);
        var policy = new Policy(db, scope);
        var orders = new Orders(db, "none", Optional.of(new PolicyGuard(policy)));
        var api = new OrderApi(orders);
        var action = new OrderApi.Action("REFUND", BigDecimal.valueOf(500), null, true);
        policy.update(new Policy.Rules(BigDecimal.valueOf(200), BigDecimal.valueOf(900), false, policy.current().version()));
        assertThrows(ResponseStatusException.class, () -> api.act(() -> "alice", "1001", "a", action));
        scope.update("REFUND", new ScopeRegistry.Scope("REFUND", false, "orderId,amount"));
        assertThrows(ResponseStatusException.class, () ->
                orders.execute("alice", "1001", "REFUND", action.amount(), null, "a", true));
        assertEquals(0, db.queryForObject("select count(*) from refunds", Integer.class));
        scope.update("REFUND", new ScopeRegistry.Scope("REFUND", true, "orderId,amount"));
        orders.execute("alice", "1001", "REFUND", action.amount(), null, "a", true);
        assertEquals(1, db.queryForObject("select count(*) from refunds", Integer.class));
    }
}
