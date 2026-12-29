package ai.resolve;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class EvaluationTest {
    @Test void scoreAndSaveOfflineModel() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V13__evaluation.sql")).execute(ds);
        var evaluation = new Evaluation(new Classifier("", "unused"), new JdbcTemplate(ds));
        assertThrows(ResponseStatusException.class, () -> evaluation.run(true));
        var score = evaluation.run(false);
        System.out.println(score);
        assertEquals(300, score.total());
        assertEquals(0, score.missedSafety());
        assertEquals(0, score.failures());
        assertTrue(score.getAccuracy() >= .95);
        assertTrue(score.getScopeRecall() >= .9);
        assertTrue(score.getScopePrecision() >= .95);
        assertEquals(score, evaluation.history().getFirst().score());
    }
}
