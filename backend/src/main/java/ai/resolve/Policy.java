package ai.resolve;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/policies")
class Policy {
    private final JdbcTemplate jdbc;
    private final ScopeRegistry registry;

    Policy(JdbcTemplate jdbc, ScopeRegistry registry) {
        this.jdbc = jdbc;
        this.registry = registry;
    }

    record Rules(BigDecimal autoLimit, BigDecimal supervisorLimit, boolean humanOnly, int version,
                 String riskKeywords) {
        Rules(BigDecimal autoLimit, BigDecimal supervisorLimit, boolean humanOnly, int version) {
            this(autoLimit, supervisorLimit, humanOnly, version, null);
        }

        boolean flags(String text) {
            if (riskKeywords == null || riskKeywords.isBlank() || text == null) return false;
            String normalized = normalize(text);
            return Arrays.stream(riskKeywords.split(",")).map(Policy::normalize)
                    .filter(k -> !k.isEmpty()).anyMatch(normalized::contains);
        }

        private static boolean valid(BigDecimal n) {
            return n != null && n.signum() >= 0 && n.scale() <= 2 && n.compareTo(BigDecimal.TEN.pow(12)) < 0;
        }
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("\\p{Cf}", "").replaceAll("\\s+", " ").strip();
    }

    private static Rules read(ResultSet rs, int row) throws SQLException {
        return new Rules(rs.getBigDecimal("auto_limit"), rs.getBigDecimal("supervisor_limit"),
                rs.getBoolean("human_only"), rs.getInt("version"), rs.getString("risk_keywords"));
    }

    @GetMapping
    Rules current() {
        return jdbc.queryForObject("select * from policies order by version desc limit 1", Policy::read);
    }

    @GetMapping("/history")
    List<Rules> history() {
        return jdbc.query("select * from policies order by version desc", Policy::read);
    }

    @PutMapping
    Rules update(@RequestBody Rules request) {
        if (!Rules.valid(request.autoLimit()) || !Rules.valid(request.supervisorLimit()) ||
                request.autoLimit().compareTo(request.supervisorLimit()) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid refund limits");
        }
        var previous = current();
        if (request.version() != previous.version()) throw new ResponseStatusException(HttpStatus.CONFLICT);
        String keywords = Objects.requireNonNullElse(request.riskKeywords(), previous.riskKeywords());
        if (keywords.length() > 500) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        try {
            jdbc.update("""
                    insert into policies(version,auto_limit,supervisor_limit,human_only,risk_keywords)
                    values(?,?,?,?,?)
                    """, request.version()+1, request.autoLimit(), request.supervisorLimit(), request.humanOnly(), keywords);
        } catch (DuplicateKeyException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return jdbc.queryForObject("select * from policies where version=?", Policy::read, request.version()+1);
    }

    Decision decide(Intent in, int clarifyCount) {
        return decide(in, clarifyCount, null);
    }

    Decision decide(Intent in, int clarifyCount, String message) {
        var rules = current();
        if (!in.wantsHuman() && (rules.flags(message) || rules.flags(in.address())))
            return new Decision("ESCALATE", "RISK", rules.version());
        return evaluate(in, clarifyCount, rules, registry.list());
    }

    static Decision evaluate(Intent in, int clarifyCount, Rules rules, List<ScopeRegistry.Scope> scopes) {
        int v = rules.version();
        if (in.wantsHuman()) return new Decision("ESCALATE", "CUSTOMER_REQUEST", v);
        if (in.risk()) return new Decision("ESCALATE", "RISK", v);
        if ("MODEL_FAILURE".equals(in.code())) return new Decision("ESCALATE", "MODEL_FAILURE", v);
        if (rules.humanOnly()) return new Decision("ESCALATE", "HUMAN_ONLY", v);

        var scope = scopes.stream().filter(s -> s.enabled() && s.code().equals(in.code())).findFirst();
        if (scope.isEmpty()) return new Decision("OUT_OF_SCOPE", "UNSUPPORTED", v);

        // The registry cannot disable a tool's minimum input requirements.
        var required = new LinkedHashSet<String>();
        if (!"KNOWLEDGE".equals(in.code())) required.add("orderId");
        if ("REFUND".equals(in.code())) required.add("amount");
        if ("ADDRESS".equals(in.code())) required.add("address");
        required.addAll(scope.get().fields());
        for (String field : required) {
            boolean missing = switch (field) {
                case "orderId" -> in.orderId() == null || in.orderId().isBlank();
                case "amount" -> !Rules.valid(in.amount()) || in.amount().signum() == 0;
                case "address" -> in.address() == null || in.address().isBlank();
                default -> true;
            };
            if (missing) return clarifyCount < 2
                    ? new Decision("CLARIFY", "MISSING_" + field, v)
                    : new Decision("ESCALATE", "UNCLEAR", v);
        }
        if ("DAMAGE".equals(in.code())) return new Decision("ESCALATE", "DAMAGE", v);
        if ("REFUND".equals(in.code())) {
            if (in.amount().compareTo(rules.supervisorLimit()) > 0)
                return new Decision("ESCALATE", "SUPERVISOR_REQUIRED", v);
            if (in.amount().compareTo(rules.autoLimit()) > 0)
                return new Decision("ESCALATE", "APPROVAL_REQUIRED", v);
        }
        return new Decision("RESOLVE", "AUTO", v);
    }
}
