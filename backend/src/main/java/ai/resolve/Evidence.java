package ai.resolve;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1/orders/{orderId}/evidence")
class Evidence {
    static final int MAX_BYTES = 3 * 1024 * 1024;
    private static final Set<String> STAFF = Set.of("ROLE_ADMIN", "ROLE_SUPERVISOR", "ROLE_AGENT");
    private final JdbcTemplate db;
    private final Orders orders;

    Evidence(JdbcTemplate db, Orders orders) {
        this.db = db;
        this.orders = orders;
    }

    private String owner(Authentication user, String customer) {
        if (customer == null || customer.equals(user.getName())) return user.getName();
        if (user.getAuthorities().stream().noneMatch(role -> STAFF.contains(role.getAuthority())))
            throw new ResponseStatusException(FORBIDDEN);
        return customer;
    }

    @GetMapping
    List<Map<String, String>> list(Authentication user, @PathVariable String orderId,
                                   @RequestParam(required = false) String customer) {
        return db.query("select id from evidence where customer=? and order_id=? order by created_at",
                (rs, i) -> Map.of("id", rs.getString(1)), owner(user, customer), orderId);
    }

    @GetMapping("/{id}")
    ResponseEntity<byte[]> photo(Authentication user, @PathVariable String orderId, @PathVariable String id,
                                  @RequestParam(required = false) String customer) {
        return db.query("select mime,photo from evidence where customer=? and order_id=? and id=?",
                (rs, i) -> ResponseEntity.ok().contentType(MediaType.parseMediaType(rs.getString(1)))
                        .cacheControl(CacheControl.noStore()).body(rs.getBytes(2)),
                owner(user, customer), orderId, id).stream().findFirst()
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    @PostMapping
    @Transactional
    public Map<String, String> upload(Authentication user, @PathVariable String orderId, @RequestParam MultipartFile file) {
        byte[] bytes = sanitize(file);
        String customer = user.getName();
        orders.find(customer, orderId).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        if (list(user, orderId, null).size() >= 5)
            throw new ResponseStatusException(CONFLICT, "Five photos allowed per order");
        var id = UUID.randomUUID().toString();
        db.update("insert into evidence(id,customer,order_id,mime,photo) values(?,?,?,?,?)",
                id, customer, orderId, file.getContentType(), bytes);
        return Map.of("id", id);
    }

    // Bound decoded pixels before allocation and strip EXIF, names and trailing content.
    static byte[] sanitize(MultipartFile file) {
        if (file.isEmpty() || file.getSize() > MAX_BYTES)
            throw new ResponseStatusException(BAD_REQUEST, "Provide a photo up to 3 MB");
        try (var source = file.getInputStream(); var input = new MemoryCacheImageInputStream(source)) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new ResponseStatusException(UNSUPPORTED_MEDIA_TYPE);
            var reader = readers.next();
            try {
                String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
                if (!Set.of("jpeg", "png").contains(format) || !("image/" + format).equals(file.getContentType()))
                    throw new ResponseStatusException(UNSUPPORTED_MEDIA_TYPE);
                reader.setInput(input, true, true);
                if ((long) reader.getWidth(0) * reader.getHeight(0) > 12_000_000)
                    throw new ResponseStatusException(BAD_REQUEST, "Maximum 12 megapixels");
                var output = new ByteArrayOutputStream();
                if (!ImageIO.write(reader.read(0), format, output) || output.size() > MAX_BYTES)
                    throw new ResponseStatusException(BAD_REQUEST, "Cannot store this image");
                return output.toByteArray();
            } finally {
                reader.dispose();
            }
        } catch (IOException | IllegalArgumentException e) {
            throw new ResponseStatusException(BAD_REQUEST, "Invalid image");
        }
    }
}
