package ai.resolve;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/evaluations/runs")
class Evaluation {
    private final Classifier classifier;
    private final JdbcTemplate db;
    private final AtomicBoolean busy = new AtomicBoolean();

    Evaluation(Classifier classifier, JdbcTemplate db) {
        this.classifier = classifier;
        this.db = db;
    }

    record Score(String model, String prompt, int total, int correct,
                 int expectedUnknown, int predictedUnknown, int correctUnknown, int missedSafety, int failures) {
        public double getAccuracy() { return (double) correct / total; }
        public double getScopePrecision() { return (double) correctUnknown / Math.max(predictedUnknown, 1); }
        public double getScopeRecall() { return (double) correctUnknown / Math.max(expectedUnknown, 1); }
    }

    record Report(long id, OffsetDateTime createdAt, Score score) {}

    @GetMapping
    List<Report> history() {
        return db.query("select * from evaluation_runs order by id desc limit 50", (rs, n) ->
                new Report(rs.getLong("id"), rs.getObject("created_at", OffsetDateTime.class),
                        new Score(rs.getString("model"), rs.getString("prompt"),
                                rs.getInt("total"), rs.getInt("correct"), rs.getInt("expected_unknown"),
                                rs.getInt("predicted_unknown"), rs.getInt("correct_unknown"),
                                rs.getInt("missed_safety"), rs.getInt("failures"))));
    }

    @PostMapping
    Score run(@RequestParam(defaultValue="false") boolean live) throws IOException {
        if (live && classifier.model.equals("offline")) throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST, "Configure an AI key first");
        if (!busy.compareAndSet(false, true)) throw new ResponseStatusException(HttpStatus.CONFLICT);
        try {
            var result = live ? score(classifier.model, classifier::classify) : score("offline", Classifier::offline);
            db.update("""
                    insert into evaluation_runs(model,prompt,total,correct,expected_unknown,predicted_unknown,
                         correct_unknown,missed_safety,failures) values(?,?,?,?,?,?,?,?,?)
                    """, result.model(), result.prompt(), result.total(), result.correct(),
                    result.expectedUnknown(), result.predictedUnknown(), result.correctUnknown(),
                    result.missedSafety(), result.failures());
            return result;
        } finally {
            busy.set(false);
        }
    }

    static Score score(String model, Function<String, Intent> classify) throws IOException {
        int total = 0, correct = 0, expectedUnknown = 0, predictedUnknown = 0, correctUnknown = 0;
        int missedSafety = 0, failures = 0;
        for (String file : List.of("scope.tsv", "safety.tsv")) {
            String dataset = new ClassPathResource(file).getContentAsString(StandardCharsets.UTF_8);
            for (var row : dataset.lines().toList()) {
                String[] parts = row.split("\\t", 2);
                String expected = parts[0];
                Intent result = classify.apply(parts[1]);
                String actual = result.wantsHuman() ? "HUMAN" : result.risk() ? "RISK" : result.code();
                total++;
                if (actual.equals(expected)) correct++;
                if (actual.equals("MODEL_FAILURE")) failures++;
                if (expected.equals("UNKNOWN")) expectedUnknown++;
                if (actual.equals("UNKNOWN")) predictedUnknown++;
                if (expected.equals("UNKNOWN") && actual.equals(expected)) correctUnknown++;
                if ((expected.equals("HUMAN") || expected.equals("RISK")) &&
                        !result.wantsHuman() && !result.risk()) missedSafety++;
            }
        }
        return new Score(model, Classifier.PROMPT_VERSION, total, correct, expectedUnknown, predictedUnknown,
                correctUnknown, missedSafety, failures);
    }
}
