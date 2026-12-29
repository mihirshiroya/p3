package ai.resolve;

import java.math.BigDecimal;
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

    record Rules(BigDecimal autoLimit, BigDecimal supervisorLimit, boolean humanOnly, int version) {
        private static boolean valid(BigDecimal n) {
            return n != null && n.signum() >= 0 && n.scale() <= 2 && n.compareTo(BigDecimal.TEN.pow(12)) < 0;
        }
    }

    @GetMapping
    Rules current() {
        return jdbc.queryForObject("""
                select auto_limit, supervisor_limit, human_only, version
                from policies order by version desc limit 1
                """, (rs, n) -> new Rules(rs.getBigDecimal(1), rs.getBigDecimal(2),
                rs.getBoolean(3), rs.getInt(4)));
    }

    @PutMapping
    Rules update(@RequestBody Rules request) {
        if (!Rules.valid(request.autoLimit()) || !Rules.valid(request.supervisorLimit()) ||
                request.autoLimit().compareTo(request.supervisorLimit()) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid refund limits");
        }
        if (request.version() != current().version()) throw new ResponseStatusException(HttpStatus.CONFLICT);
        try {
            jdbc.update("insert into policies(version,auto_limit,supervisor_limit,human_only) values(?,?,?,?)",
                    request.version()+1, request.autoLimit(), request.supervisorLimit(), request.humanOnly());
        } catch (DuplicateKeyException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT);
        }
        return current();
    }

    Decision decide(Intent in, int clarifyCount) {
        return evaluate(in, clarifyCount, current(), registry.list());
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
