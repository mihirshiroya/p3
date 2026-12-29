package ai.resolve;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

interface OrderTools {
    Optional<Orders.Order> find(String email, String orderId);
    String execute(String email, String orderId, String action, BigDecimal amount,
                   String address, String key, boolean approved);
}

interface OrderGuard {
    boolean permits(String action, String orderId, BigDecimal amount, String address, boolean approved);
}

@Service
@Transactional(noRollbackFor = ResponseStatusException.class)
public class Orders implements OrderTools {
    public record Order(String id, String status, BigDecimal amount, String address) {}

    private final JdbcTemplate db;
    private final String fault;
    private final OrderGuard guard;

    Orders(JdbcTemplate db, @Value("${mock.orders.fault:none}") String fault, Optional<OrderGuard> guard) {
        this.db = db;
        this.fault = fault;
        this.guard = guard.orElse((action, id, amount, address, approved) ->
                !action.equals("REFUND") || approved || amount.compareTo(BigDecimal.valueOf(2000)) <= 0);
    }

    // Serialize initialization, idempotency checks and mock payment settlement per customer.
    private void initialize(String email) {
        if (db.queryForList("select email from users where email=? for update", email).isEmpty())
            throw new ResponseStatusException(NOT_FOUND);
        if (db.queryForObject("select count(*) from orders where customer=?", Integer.class, email) == 0) {
            seed(email, "1001", "PROCESSING", 1500);
            seed(email, "1002", "DELIVERED", 50000);
            seed(email, "1003", "SHIPPED", 2500);
        }
    }

    private void seed(String email, String id, String status, int amount) {
        db.update("insert into orders(customer,id,status,address) values(?,?,?,?)", email, id, status, "Central Road, Mumbai");
        db.update("insert into payments(customer,order_id,amount) values(?,?,?)", email, id, amount);
    }

    private void checkAvailability() {
        switch (fault) {
            case "timeout" -> throw new ResponseStatusException(GATEWAY_TIMEOUT, "Order service timed out");
            case "fail" -> throw new ResponseStatusException(BAD_GATEWAY, "Order service unavailable");
        }
    }

    public List<Order> list(String email) {
        checkAvailability();
        initialize(email);
        return db.query("""
                select o.id,o.status,p.amount,o.address from orders o join payments p
                  on p.customer=o.customer and p.order_id=o.id where o.customer=? order by o.id
                """, (rs, i) -> new Order(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getString(4)), email);
    }

    public Optional<Order> find(String email, String id) {
        return list(email).stream().filter(order -> order.id().equals(id)).findFirst();
    }

    public String execute(String email, String id, String action, BigDecimal amount,
                          String address, String key, boolean approved) {
        if (key == null || key.isBlank() || key.length() > 128 || action == null)
            throw new ResponseStatusException(BAD_REQUEST, "Action and idempotency key required");
        boolean refund = action.equals("REFUND");
        boolean move = action.equals("ADDRESS");
        if (refund && (amount == null || amount.signum() <= 0 || amount.scale() > 2))
            throw new ResponseStatusException(BAD_REQUEST, "Enter a positive amount in rupees and paise");
        if (move && (address == null || address.isBlank() || address.length() > 256))
            throw new ResponseStatusException(BAD_REQUEST, "A valid delivery address is required");

        Order order = find(email, id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
        var previous = db.query("select order_id,action,amount,address,result from tool_calls where customer=? and request_key=?",
                (rs, i) -> {
                    if (!id.equals(rs.getString(1)) || !action.equals(rs.getString(2))
                            || (refund && amount.compareTo(rs.getBigDecimal(3)) != 0)
                            || (move && !Objects.equals(address, rs.getString(4))))
                        throw new ResponseStatusException(CONFLICT, "Key already used for another request");
                    return rs.getString(5);
                }, email, key);
        if (!previous.isEmpty()) return previous.getFirst();

        String next = switch (action) {
            case "CANCEL" -> order.status().equals("PROCESSING") ? "CANCELLED" : null;
            case "ADDRESS" -> order.status().equals("PROCESSING") ? order.status() : null;
            case "RETURN" -> order.status().equals("DELIVERED") ? "RETURN_REQUESTED" : null;
            case "REFUND" -> !order.status().equals("REFUNDED") && amount.compareTo(order.amount()) <= 0 ? "REFUNDED" : null;
            default -> throw new ResponseStatusException(BAD_REQUEST, "Unsupported order action");
        };
        if (next == null) throw new ResponseStatusException(CONFLICT, "Order is ineligible");
        if (!guard.permits(action, id, amount, address, approved))
            throw new ResponseStatusException(FORBIDDEN, "Policy does not authorize this action");

        String result = "Order #" + id + ": " + switch (action) {
            case "ADDRESS" -> "delivery address updated.";
            case "REFUND" -> "INR " + amount.toPlainString() + " refunded.";
            case "CANCEL" -> "cancelled.";
            default -> "return requested.";
        };
        db.update("insert into tool_calls(customer,order_id,request_key,action,amount,address,result) values(?,?,?,?,?,?,?)",
                email, id, key, action, refund ? amount : null, move ? address : null, result);
        if (refund)
            db.update("insert into refunds(customer,order_id,request_key,amount) values(?,?,?,?)", email, id, key, amount);
        int updates = db.update("update orders set status=?, address=? where customer=? and id=? and status=?",
                next, move ? address : order.address(), email, id, order.status());
        if (updates != 1) throw new IllegalStateException("Unexpected order state");
        return result;
    }
}
