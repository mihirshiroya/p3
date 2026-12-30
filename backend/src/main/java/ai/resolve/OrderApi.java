package ai.resolve;

import java.math.BigDecimal;
import java.security.Principal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/v1/orders")
class OrderApi {
    private final Orders orders;

    OrderApi(Orders orders) {
        this.orders = orders;
    }

    @GetMapping
    List<Orders.Order> list(Principal user) {
        return orders.list(user.getName());
    }

    @GetMapping("/{id}")
    Orders.Order get(Principal user, @PathVariable String id) {
        return orders.find(user.getName(), id).orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    @GetMapping("/{id}/payment")
    Orders.Payment payment(Principal user, @PathVariable String id) {
        return orders.payment(user.getName(), id);
    }

    @GetMapping("/{id}/actions")
    Map<String, String> receipt(Principal user, @PathVariable String id, @RequestHeader("Idempotency-Key") String key) {
        return Map.of("result", orders.receipt(user.getName(), id, key));
    }

    record Action(String action, BigDecimal amount, String address, boolean confirmed) {}

    @PostMapping("/{id}/actions")
    Map<String, String> act(Principal user, @PathVariable String id, @RequestHeader("Idempotency-Key") String key,
                            @RequestBody Action request) {
        if (!request.confirmed()) throw new ResponseStatusException(CONFLICT, "Please confirm the action");
        return Map.of("result", orders.execute(user.getName(), id, request.action(), request.amount(),
                request.address(), key, false));
    }
}
