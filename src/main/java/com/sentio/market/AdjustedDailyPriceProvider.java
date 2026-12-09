package com.sentio.market;

import reactor.core.publisher.Flux;
import java.time.LocalDate;

/** Implement only after storage, training and display rights are confirmed. */
public interface AdjustedDailyPriceProvider {
    Flux<AdjustedDailyBar> history(String canonicalSecurityKey, LocalDate from, LocalDate to);
}
