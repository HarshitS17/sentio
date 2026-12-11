package com.sentio.market;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CorporateEventSourceRegistryTest {
    @Test
    void identifiesFiveIssuerFamiliesAndRequiresExplicitGrantsForAllNineSources() {
        var registry = new CorporateEventSourceRegistry();
        var catalog = new NseSecurityCatalog();
        var owners = Map.of("RELIANCE_IR", "RELIANCE", "TCS_IR", "TCS", "INFY_IR", "INFY",
                "HDFCBANK_IR", "HDFCBANK", "ICICIBANK_IR", "ICICIBANK");
        assertThat(registry.sources()).hasSize(9);
        owners.forEach((id, symbol) -> {
            assertThat(registry.sources().get(id).ownerSymbol()).isEqualTo(symbol);
            assertThat(catalog.find(symbol)).isPresent();
            assertThat(registry.displayableSources(symbol)).isEmpty();
        });
        for (var source : registry.sources().values()) {
            assertThat(source.permittedSymbols()).isEmpty();
            assertThat(source.rightsEvidence()).isNotBlank();
            assertThatThrownBy(() -> registry.requireApproved(source.id())).hasMessageContaining("rights");
        }
    }
}
