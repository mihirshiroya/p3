package ai.resolve;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.http.HttpStatus.*;

class OrdersTest {
    JdbcTemplate db;
    TransactionTemplate transaction;
    Orders orders;

    @BeforeEach
    void setup() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        transaction = new TransactionTemplate(new DataSourceTransactionManager(ds));
        db = new JdbcTemplate(ds);
        db.execute("create table users(email varchar(320) primary key, password_hash varchar(100), role varchar(20))");
        db.update("insert into users(email) values('alice'),('bob')");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V4__orders.sql")).execute(ds);
        orders = new Orders(db, "none", Optional.empty());
    }

    @Test
    void scopesReadsAndMutationsToOneCustomer() {
        OrderApi api = new OrderApi(orders);
        assertEquals(3, api.list(() -> "alice").size());
        assertThrows(ResponseStatusException.class, () -> api.act(() -> "alice", "1001", "a",
                new OrderApi.Action("CANCEL", null, null, false)));
        api.act(() -> "alice", "1001", "a", new OrderApi.Action("ADDRESS", null, "New address", true));
        assertEquals("New address", api.get(() -> "alice", "1001").address());
        assertNotEquals("New address", api.get(() -> "bob", "1001").address());
        api.act(() -> "alice", "1001", "b", new OrderApi.Action("CANCEL", null, null, true));
        assertEquals("CANCELLED", api.get(() -> "alice", "1001").status());
        assertEquals("PROCESSING", api.get(() -> "bob", "1001").status());
        assertThrows(ResponseStatusException.class, () -> api.act(() -> "alice", "1003", "c",
                new OrderApi.Action("ADDRESS", null, "Too late", true)));
        api.act(() -> "alice", "1002", "c", new OrderApi.Action("RETURN", null, null, true));
        assertEquals("RETURN_REQUESTED", api.get(() -> "alice", "1002").status());
    }

    @Test
    void duplicateRefundsSerializeAndReplayOnlyMatchingPayload() throws Exception {
        try (var pool = Executors.newFixedThreadPool(2)) {
            var refund = (java.util.concurrent.Callable<String>) () -> transaction.execute(status ->
                    orders.execute("alice", "1001", "REFUND", BigDecimal.TEN, null, "r", false));
            Future<String> a = pool.submit(refund);
            Future<String> b = pool.submit(refund);
            assertEquals(a.get(), b.get());
        }
        assertThrows(ResponseStatusException.class, () ->
                orders.execute("alice", "1001", "REFUND", BigDecimal.ONE, null, "r", false));
        assertThrows(ResponseStatusException.class, () ->
                orders.execute("alice", "1001", "REFUND", BigDecimal.TEN, null, "different", false));
        assertEquals(1, db.queryForObject("select count(*) from refunds", Integer.class));
    }

    @Test
    void failsClosedForInvalidAmountsMissingApprovalAndUnavailableProvider() {
        for (String amount : new String[]{"-1", "0", "0.003", "50001", "50000"})
            assertThrows(ResponseStatusException.class, () ->
                    orders.execute("bob", "1002", "REFUND", new BigDecimal(amount), null, "k", false));
        assertEquals(0, db.queryForObject("select count(*) from refunds", Integer.class));
        orders.execute("bob", "1002", "REFUND", new BigDecimal("50000"), null, "k", true);
        assertEquals(1, db.queryForObject("select count(*) from refunds", Integer.class));
        for (String fault : new String[]{"timeout", "fail"}) {
            var provider = new Orders(db, fault, Optional.empty());
            var error = assertThrows(ResponseStatusException.class, () -> provider.list("bob"));
            assertEquals(fault.equals("timeout") ? GATEWAY_TIMEOUT : BAD_GATEWAY, error.getStatusCode());
        }
    }

    @Test
    void unknownOutcomeIsReconciledAndRetriesReadTheLedgerEvenDuringOutages() {
        var timeout = new OrderApi(new Orders(db, "payment-timeout", Optional.empty()));
        var action = new OrderApi.Action("REFUND", BigDecimal.valueOf(500), null, true);
        assertEquals("SETTLED", timeout.payment(() -> "alice", "1001").status());
        var original = timeout.act(() -> "alice", "1001", "retry", action);
        var failed = new OrderApi(new Orders(db, "fail", Optional.empty()));
        assertEquals(original, failed.act(() -> "alice", "1001", "retry", action));
        assertEquals(original, failed.receipt(() -> "alice", "1001", "retry"));
        assertThrows(ResponseStatusException.class, () -> failed.receipt(() -> "bob", "1001", "retry"));
        assertThrows(ResponseStatusException.class, () -> failed.receipt(() -> "alice", "1002", "retry"));
        assertEquals("PARTIALLY_REFUNDED", failed.payment(() -> "alice", "1001").status());
        assertEquals(1, db.queryForObject("select count(*) from refunds", Integer.class));
        var unavailable = new OrderApi(new Orders(db, "payment-fail", Optional.empty()));
        assertThrows(ResponseStatusException.class, () -> unavailable.act(() -> "bob", "1001", "a", action));
        assertEquals("SETTLED", unavailable.payment(() -> "bob", "1001").status());
        assertThrows(ResponseStatusException.class, () -> unavailable.receipt(() -> "bob", "1001", "a"));
    }

    @Test
    void demoSeedIsExplicitAndDoesNotOverwriteExistingData() {
        var seed = new DemoCustomer(db, orders, "mock@example.test", UUID.randomUUID().toString());
        seed.run(null);
        var hash = db.queryForObject("select password_hash from users where email='mock@example.test'", String.class);
        assertTrue(hash.startsWith("$2"));
        seed.run(null);
        assertEquals(hash, db.queryForObject("select password_hash from users where email='mock@example.test'", String.class));
        assertEquals("REFUNDED", orders.payment("mock@example.test", "1004").status());
        assertThrows(ResponseStatusException.class, () -> orders.payment("alice", "1004"));
        assertEquals(1, db.queryForObject("select count(*) from refunds", Integer.class));
    }
}
