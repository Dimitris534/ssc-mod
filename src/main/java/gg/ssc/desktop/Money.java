package gg.ssc.desktop;

import java.math.BigDecimal;

/**
 * Whether a third-party app's money command runs on its own or asks the
 * player first (docs/design/third-party-apps.md). Ask mode always asks; Auto
 * runs within the player's limits and asks above them, naming the limit.
 */
final class Money {
    private Money() {}

    enum Decision { RUN, ASK, OVER_CALL, OVER_DAY }

    static Decision decide(String mode, BigDecimal amount, long perCall, long perDay, BigDecimal spentToday) {
        if (!"auto".equals(mode)) return Decision.ASK;
        if (amount.signum() == 0) return Decision.RUN;
        if (amount.compareTo(BigDecimal.valueOf(perCall)) > 0) return Decision.OVER_CALL;
        if (spentToday.add(amount).compareTo(BigDecimal.valueOf(perDay)) > 0) return Decision.OVER_DAY;
        return Decision.RUN;
    }
}
