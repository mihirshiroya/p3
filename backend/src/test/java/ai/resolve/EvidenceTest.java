package ai.resolve;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.Optional;
import java.util.UUID;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;

class EvidenceTest {
    @Test
    void validatesContentsAndChecksOwnerOrStaffOnRead() throws Exception {
        var ds = new DriverManagerDataSource("jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1");
        var db = new JdbcTemplate(ds);
        db.execute("create table users(email varchar(320) primary key)");
        db.update("insert into users(email) values('alice'),('bob')");
        new ResourceDatabasePopulator(new ClassPathResource("db/migration/V4__orders.sql"),
                new ClassPathResource("db/migration/V8__evidence.sql")).execute(ds);
        var api = new Evidence(db, new Orders(db, "none", Optional.empty()));
        var alice = new TestingAuthenticationToken("alice", null, "ROLE_CUSTOMER");
        var bob = new TestingAuthenticationToken("bob", null, "ROLE_CUSTOMER");
        var staff = new TestingAuthenticationToken("agent", null, "ROLE_AGENT");
        var bytes = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(10, 10, BufferedImage.TYPE_INT_RGB), "png", bytes);
        var file = new MockMultipartFile("file", "proof.png", "image/png", bytes.toByteArray());
        var bad = new MockMultipartFile("file", "fake.png", "image/png", new byte[]{1, 2, 3});
        var mismatch = new MockMultipartFile("file", "fake.jpg", "image/jpeg", bytes.toByteArray());
        assertThrows(ResponseStatusException.class, () -> api.upload(alice, "1001", bad));
        assertThrows(ResponseStatusException.class, () -> api.upload(alice, "1001", mismatch));
        var id = api.upload(alice, "1001", file).get("id");
        assertTrue(api.list(bob, "1001", null).isEmpty());
        assertThrows(ResponseStatusException.class, () -> api.photo(bob, "1001", id, null));
        assertThrows(ResponseStatusException.class, () -> api.photo(bob, "1001", id, "alice"));
        assertArrayEquals(bytes.toByteArray(), api.photo(staff, "1001", id, "alice").getBody());
        assertArrayEquals(bytes.toByteArray(), api.photo(alice, "1001", id, null).getBody());
    }
}
