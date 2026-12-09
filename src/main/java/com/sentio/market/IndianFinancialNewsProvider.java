package com.sentio.market;

import reactor.core.publisher.Flux;
import java.time.Instant;

/** Implement only for a provider whose terms cover the intended use. */
public interface IndianFinancialNewsProvider {
    Flux<IndianFinancialNews> articles(String canonicalSecurityKey, Instant from, Instant to);
}
