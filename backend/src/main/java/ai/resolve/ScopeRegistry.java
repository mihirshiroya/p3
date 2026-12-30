package ai.resolve;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/intents")
class ScopeRegistry {
    private final JdbcTemplate jdbc;

    ScopeRegistry(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    record Scope(String code, boolean enabled, String requiredFields) {
        List<String> fields() {
            if (requiredFields == null || requiredFields.isBlank()) return List.of();
            return Arrays.stream(requiredFields.split(",", -1)).map(String::strip).distinct().toList();
        }
    }

    @GetMapping
    List<Scope> list() {
        return jdbc.query("select code, enabled, required_fields from intents order by code",
                (rs, n) -> new Scope(rs.getString(1), rs.getBoolean(2), rs.getString(3)));
    }

    record Revision(String code, boolean enabled, String requiredFields, int version) {}

    @GetMapping("/{code}/history")
    List<Revision> history(@PathVariable String code) {
        return jdbc.query("""
                select code, enabled, required_fields, version from scope_history
                where code=? order by version desc
                """, (rs, n) -> new Revision(rs.getString(1), rs.getBoolean(2), rs.getString(3), rs.getInt(4)), code);
    }

    @PutMapping("/{code}")
    @Transactional
    Scope update(@PathVariable String code, @RequestBody Scope request) {
        // Administrators may restrict existing capabilities, never introduce arbitrary tools.
        var fields = request.fields();
        if (!Set.of("orderId", "amount", "address").containsAll(fields)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown required field");
        }
        String required = String.join(",", fields);
        if (jdbc.update("update intents set enabled=?, required_fields=? where code=?",
                request.enabled(), required, code) != 1) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        // The update above locks this capability until the revision has also been recorded.
        jdbc.update("""
                insert into scope_history(code,version,enabled,required_fields)
                select ?,max(version)+1,?,? from scope_history where code=?
                """, code, request.enabled(), required, code);
        return new Scope(code, request.enabled(), required);
    }
}
