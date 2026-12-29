package ai.resolve;

import java.math.BigDecimal;

public record Intent(String code, String orderId, BigDecimal amount, String address,
                     boolean wantsHuman, boolean risk, String sentiment) {}
