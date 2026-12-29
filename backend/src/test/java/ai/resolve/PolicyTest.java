package ai.resolve;

import java.math.BigDecimal;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PolicyTest {
    @ParameterizedTest
    @CsvSource({
            "UNKNOWN,true,true,false,0,,,ESCALATE,CUSTOMER_REQUEST",
            "UNKNOWN,false,true,false,0,,,ESCALATE,RISK",
            "MODEL_FAILURE,false,false,false,0,,,ESCALATE,MODEL_FAILURE",
            "TRACK,false,false,true,0,1001,,ESCALATE,HUMAN_ONLY",
            "UNKNOWN,false,false,false,0,,,OUT_OF_SCOPE,UNSUPPORTED",
            "CANCEL,false,false,false,0,1001,,OUT_OF_SCOPE,UNSUPPORTED",
            "TRACK,false,false,false,0,,,CLARIFY,MISSING_orderId",
            "TRACK,false,false,false,1,,,CLARIFY,MISSING_orderId",
            "TRACK,false,false,false,2,,,ESCALATE,UNCLEAR",
            "TRACK,false,false,false,0,1001,,RESOLVE,AUTO",
            "REFUND,false,false,false,0,1001,,CLARIFY,MISSING_amount",
            "REFUND,false,false,false,0,1001,0,CLARIFY,MISSING_amount",
            "REFUND,false,false,false,0,1001,-1,CLARIFY,MISSING_amount",
            "REFUND,false,false,false,0,1001,0.001,CLARIFY,MISSING_amount",
            "REFUND,false,false,false,0,1001,2000,RESOLVE,AUTO",
            "REFUND,false,false,false,0,1001,2000.01,ESCALATE,APPROVAL_REQUIRED",
            "REFUND,false,false,false,0,1001,10000,ESCALATE,APPROVAL_REQUIRED",
            "REFUND,false,false,false,0,1001,10000.01,ESCALATE,SUPERVISOR_REQUIRED",
            "DAMAGE,false,false,false,0,1002,,ESCALATE,DAMAGE",
            "ADDRESS,false,false,false,0,1001,,CLARIFY,MISSING_address",
            "KNOWLEDGE,false,false,false,0,,,RESOLVE,AUTO"
    })
    void decision(String code, boolean human, boolean risk, boolean locked, int count,
                  String id, BigDecimal amount, String action, String reason) {
        var rules = new Policy.Rules(new BigDecimal("2000"), new BigDecimal("10000"), locked, 3);
        var input = new Intent(code, id, amount, null, human, risk, "NEUTRAL");
        var scopes = Stream.of("CANCEL", "TRACK", "REFUND", "DAMAGE", "ADDRESS", "KNOWLEDGE")
                .map(c -> new ScopeRegistry.Scope(c, !c.equals("CANCEL"), "")).toList();
        assertEquals(new Decision(action, reason, 3), Policy.evaluate(input, count, rules, scopes));
    }
}
