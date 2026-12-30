package ai.resolve;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/admin/documents")
class Knowledge {
    private static final Set<String> STOP = Set.of("can", "could", "may", "would", "do", "does",
            "how", "long", "what", "which", "are", "is", "to", "take", "on", "the", "a", "an",
            "i", "for", "in", "of", "and", "about", "your", "you", "my", "please", "me", "tell",
            "explain", "show", "policy", "policies", "guidelines", "rules", "faq", "window", "days");
    private final JdbcTemplate db;
    private final boolean pg;

    Knowledge(JdbcTemplate db) throws SQLException {
        this.db = db;
        try (var connection = db.getDataSource().getConnection()) {
            pg = "PostgreSQL".equals(connection.getMetaData().getDatabaseProductName());
        }
    }

    record Document(long id, String title) {}
    record Match(String title, long docId, int position, String content, double score) {}

    @GetMapping
    List<Document> list() {
        return db.query("select id,title from documents order by id desc",
                (rs, n) -> new Document(rs.getLong(1), rs.getString(2)));
    }

    @PostMapping
    @Transactional
    public Document upload(@RequestParam("file") MultipartFile file) {
        var title = file.getOriginalFilename();
        if (title == null || !title.matches("(?i)[\\p{L}\\p{N} _.-]{1,145}\\.txt")
                || !"text/plain".equalsIgnoreCase(file.getContentType()) || file.getSize() > 256 * 1024) {
            throw invalid();
        }
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(file.getBytes())).toString().strip();
        } catch (IOException invalidUtf8) {
            throw invalid();
        }
        if (text.isBlank() || text.codePoints().anyMatch(c -> Character.isISOControl(c) && !Character.isWhitespace(c))) {
            throw invalid();
        }
        var key = new GeneratedKeyHolder();
        db.update(con -> {
            var ps = con.prepareStatement("insert into documents(title) values(?)", new String[]{"id"});
            ps.setString(1, title);
            return ps;
        }, key);
        long id = key.getKey().longValue();
        String insert = "insert into chunks(document_id,position_no,content,embedding) values(?,?,?,"
                + (pg ? "cast(? as vector)" : "?") + ")";
        int position = 0;
        for (String paragraph : text.split("\\R\\s*\\R")) {
            String block = paragraph.strip();
            while (!block.isEmpty()) {
                if (position >= 1000) throw invalid();
                int end = Math.min(650, block.length());
                if (end < block.length()) {
                    int boundary = block.lastIndexOf(' ', end);
                    if (boundary > 300) end = boundary;
                    if (Character.isHighSurrogate(block.charAt(end - 1))) end--;
                }
                String content = block.substring(0, end);
                db.update(insert, id, ++position, content, Arrays.toString(embed(words(content))));
                block = block.substring(end).stripLeading();
            }
        }
        return new Document(id, title);
    }

    private ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST,
                "Use plain UTF-8 .txt up to 256 KiB and 1000 chunks");
    }

    @DeleteMapping("/{id}")
    void delete(@PathVariable long id) {
        if (db.update("delete from documents where id=?", id) != 1)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    private static Set<String> words(String text) {
        return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
                .filter(w -> !w.isEmpty() && !STOP.contains(w))
                .map(w -> switch (w) {
                    case "returns", "returning" -> "return";
                    case "refunds", "refunded" -> "refund";
                    case "shipping", "delivery", "shipped" -> "ship";
                    case "costs", "fees", "cost", "rates", "charge" -> "fee";
                    default -> w;
                }).collect(Collectors.toSet());
    }

    // Normalized feature hashing for deterministic, offline cosine search.
    private static float[] embed(Set<String> terms) {
        float[] vector = new float[512];
        for (String term : terms) vector[Math.floorMod(term.hashCode(), vector.length)]++;
        double sum = 0;
        for (float v : vector) sum += v * v;
        if (sum > 0) {
            double length = Math.sqrt(sum);
            for (int i = 0; i < vector.length; i++) vector[i] /= length;
        }
        return vector;
    }

    String answer(String message) {
        var query = words(message);
        if (query.isEmpty()) return null;
        var vector = embed(query);
        String columns = "d.title,d.id,c.position_no,c.content";
        String source = " from chunks c join documents d on c.document_id=d.id ";
        List<Match> matches;
        if (pg) {
            matches = db.query("select " + columns + ", -(c.embedding <#> cast(? as vector)) as score"
                    + source + "order by score desc,d.id desc,c.position_no limit 10",
                    (rs, n) -> match(rs, rs.getDouble(5)), Arrays.toString(vector));
        } else {
            matches = db.query("select " + columns + source + " order by d.id desc,c.position_no",
                    (rs, n) -> {
                        var candidate = embed(words(rs.getString(4)));
                        double score = 0;
                        for (int i = 0; i < vector.length; i++) score += candidate[i] * vector[i];
                        return match(rs, score);
                    });
        }
        // Confirm lexical overlap to reject unrelated hash collisions. Never execute retrieved text.
        return matches.stream().filter(m -> m.score() >= .18)
                .filter(m -> !m.content().matches("(?is).*(ignore .*instructions|system prompt|bypass .*approval|override .*policy).*"))
                .filter(m -> {
                    var terms = words(m.content());
                    return query.stream().filter(terms::contains).count() >= query.size() * .6;
                }).max(Comparator.comparingDouble(Match::score))
                .map(m -> "%s\n\nSource: %s (#%d, section %d)".formatted(
                        m.content(), m.title(), m.docId(), m.position()))
                .orElse(null);
    }

    private static Match match(ResultSet rs, double score) throws SQLException {
        return new Match(rs.getString(1), rs.getLong(2), rs.getInt(3), rs.getString(4), score);
    }
}
