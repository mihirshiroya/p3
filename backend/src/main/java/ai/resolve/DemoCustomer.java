package ai.resolve;

import java.nio.charset.StandardCharsets;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Optional first-run fixtures. Never alter an existing customer's credentials or business data. */
@Component
class DemoCustomer implements ApplicationRunner {
    private final JdbcTemplate db;
    private final Orders orders;
    private final String email;
    private final String password;

    DemoCustomer(JdbcTemplate db, Orders orders, @Value("${resolve.demo.customer:}") String email,
                 @Value("${resolve.demo.password:}") String password) {
        this.db = db;
        this.orders = orders;
        this.email = email.strip().toLowerCase(Locale.ROOT);
        this.password = password;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (email.isEmpty() && password.isEmpty()) return;
        if (!email.matches("[^@\\s]+@[^@\\s]+[.][^@\\s]+") || email.length() > 254 ||
                password.isBlank() || password.length() < 12 || password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new IllegalArgumentException("Set a valid demo email and a password of 12+ characters (max 72 bytes)");
        if (!db.queryForList("select email from users where email=?", email).isEmpty()) return;
        db.update("insert into users(email,password_hash,role) values(?,?,'CUSTOMER')", email,
                new BCryptPasswordEncoder(11).encode(password));
        orders.payment(email, "1001");
        db.update("insert into orders(customer,id,status,address) values(?,'1004','REFUNDED','Central Road, Mumbai')", email);
        db.update("insert into payments(customer,order_id,amount) values(?,'1004',499)", email);
        db.update("""
            insert into tool_calls(customer,order_id,request_key,action,amount,result)
            values(?,'1004','demo-history','REFUND',499,'Order #1004: INR 499 refunded.')
            """, email);
        db.update("insert into refunds(customer,order_id,request_key,amount) values(?,'1004','demo-history',499)", email);
    }
}
