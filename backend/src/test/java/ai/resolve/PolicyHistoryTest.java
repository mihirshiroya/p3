package ai.resolve;

import java.math.BigDecimal;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class PolicyHistoryTest {
    @Test void revisionsTakeEffectAndCannotEraseMinimumRequirements() {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V5__scope.sql"),
                new ClassPathResource("db/migration/V6__policy.sql"),
                new ClassPathResource("db/migration/V16__scope_history.sql")).execute(ds);
        var jdbc = new JdbcTemplate(ds);
        var registry = new ScopeRegistry(jdbc);
        var policy = new Policy(jdbc, registry);
        var original = policy.current();
        var rules = policy.update(new Policy.Rules(BigDecimal.ONE, BigDecimal.TEN, false, 1, "recall, unsafe product"));
        assertEquals(2, rules.version());
        assertEquals(original, policy.history().getLast());
        assertThrows(ResponseStatusException.class, () -> policy.update(original));
        var intent = Classifier.offline("Track 1001");
        assertEquals("AUTO", policy.decide(intent, 0).reason());
        assertEquals("RISK", policy.decide(intent, 0, "UNSAFE   product").reason());
        assertEquals("CUSTOMER_REQUEST", policy.decide(Classifier.offline("human"), 0, "recall").reason());
        var next = policy.update(new Policy.Rules(BigDecimal.ZERO, BigDecimal.ONE, false, 2));
        assertEquals(rules.riskKeywords(), next.riskKeywords());

        registry.update("TRACK", new ScopeRegistry.Scope("TRACK", false, ""));
        assertEquals("UNSUPPORTED", policy.decide(intent, 0).reason());
        registry.update("TRACK", new ScopeRegistry.Scope("TRACK", true, ""));
        assertEquals("MISSING_orderId", policy.decide(Classifier.offline("Track"), 0).reason());
        assertEquals(3, registry.history("TRACK").size());
        assertFalse(registry.history("TRACK").get(1).enabled());
        assertThrows(ResponseStatusException.class, () -> registry.update(
                "TRACK", new ScopeRegistry.Scope("TRACK", true, "password")));
        assertThrows(ResponseStatusException.class, () -> registry.update(
                "TRANSFER", new ScopeRegistry.Scope("TRANSFER", true, "")));
    }
}
