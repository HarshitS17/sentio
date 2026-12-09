package com.sentio.market;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Adjusted daily bars are distinct from raw Kafka price observations. */
public record AdjustedDailyBar(String canonicalSecurityKey, LocalDate sessionDate,
                               BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
                               BigDecimal adjustedClose, long volume, String adjustmentMethod,
                               AdjustmentStatus adjustmentStatus,
                               MarketDataProvenance provenance) {
    public AdjustedDailyBar {
        if (canonicalSecurityKey == null || sessionDate == null || open == null || high == null
                || low == null || close == null || open.signum() <= 0 || low.signum() <= 0
                || high.compareTo(low) < 0 || close.signum() <= 0 || volume < 0
                || adjustmentStatus == null || provenance == null)
            throw new IllegalArgumentException("Invalid adjusted daily bar");
        if (adjustmentStatus == AdjustmentStatus.VERIFIED && (adjustedClose == null
                || adjustedClose.signum() <= 0 || adjustmentMethod == null || adjustmentMethod.isBlank()))
            throw new IllegalArgumentException("Verified adjustment requires a genuine adjusted close and method");
        if (adjustmentStatus != AdjustmentStatus.VERIFIED && adjustedClose != null)
            throw new IllegalArgumentException("Unresolved adjustment cannot expose adjusted close");
    }

    public enum AdjustmentStatus { VERIFIED, UNRESOLVED_CORPORATE_ACTIONS, UNAVAILABLE }
}
