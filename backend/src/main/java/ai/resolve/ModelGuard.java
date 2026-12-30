package ai.resolve;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Per-conversation usage survives process restarts. Provider health is local to this instance. */
@Component
class ModelGuard {
    static final int OUTPUT_LIMIT = 192;
    private static final int PROMPT_ALLOWANCE = 2048;
    private final JdbcTemplate db;
    private final int budget;
    private final Clock clock;
    private int failures;
    private long nextProbe;
    private boolean probing;

    @Autowired
    ModelGuard(JdbcTemplate db, @Value("${resolve.ai.token-budget:32768}") int budget) {
        this(db, budget, Clock.systemUTC());
    }

    ModelGuard(JdbcTemplate db, int budget, Clock clock) {
        this.db = db;
        this.budget = budget;
        this.clock = clock;
    }

    // The message transaction already holds the conversation row lock.
    private boolean reserve(String chat, String masked) {
        // UTF-8 byte length upper-bounds the text's byte-pair tokens. Reserve the
        // schema, instruction and completion allowance even for failed requests.
        int cost = PROMPT_ALLOWANCE + OUTPUT_LIMIT + masked.getBytes(StandardCharsets.UTF_8).length;
        if (cost > budget) return false;
        if (db.update("""
                update model_usage set reserved_tokens=reserved_tokens+?, calls=calls+1
                where chat=? and reserved_tokens<=?
                """, cost, chat, budget-cost) == 1) return true;
        return db.update("""
                insert into model_usage(chat,reserved_tokens,calls)
                select ?,?,1 where not exists(select 1 from model_usage where chat=?)
                """, chat, cost, chat) == 1;
    }

    private synchronized boolean permit() {
        if (failures < 3) return true;
        if (probing || clock.millis() < nextProbe) return false;
        probing = true;
        return true;
    }

    private synchronized void finish(boolean success) {
        probing = false;
        if (success) failures = 0;
        else if (++failures >= 3) nextProbe = clock.millis() + 30_000;
    }

    Classifier.Proposal invoke(String chat, String masked, Supplier<Classifier.Proposal> provider) {
        if (!permit()) throw new IllegalStateException("Provider unavailable");
        boolean attempted = false;
        boolean success = false;
        try {
            if (chat != null && !reserve(chat, masked)) throw new IllegalStateException("Model budget exhausted");
            attempted = true;
            var result = provider.get();
            if (result == null || result.code() == null || result.sentiment() == null)
                throw new IllegalStateException("Invalid classification");
            success = true;
            return result;
        } finally {
            if (attempted) finish(success);
            else releaseProbe();
        }
    }

    private synchronized void releaseProbe() { probing = false; }
}
