package ai.resolve;

import java.math.BigDecimal;
import java.util.Set;
import org.springframework.stereotype.Component;

/** Recheck the current policy at execution time, including direct REST requests. */
@Component
record PolicyGuard(Policy policy) implements OrderGuard {
    @Override
    public boolean permits(String action, String orderId, BigDecimal amount, String address, boolean approved) {
        var intent = new Intent(action, orderId, amount, address, false, false, "NEUTRAL");
        var decision = policy.decide(intent, 0);
        return decision.action().equals("RESOLVE") || (approved && action.equals("REFUND")
                && Set.of("APPROVAL_REQUIRED", "SUPERVISOR_REQUIRED").contains(decision.reason()));
    }
}
