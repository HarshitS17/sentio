package com.sentio.market;

import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Set;

/** Empty in production until reviewed collection and storage rights are configured. */
@Component
public class ProspectiveSourcePermissions {
    private final Map<String, Grant> grants;

    public ProspectiveSourcePermissions() { this(Map.of()); }

    public ProspectiveSourcePermissions(Map<String, Grant> grants) { this.grants = Map.copyOf(grants); }

    public void require(ProspectiveObservation observation) {
        requireSource(observation.sourceId(), observation.type(), observation.securityKey(),
                observation.ticker(), observation.permissionRef(), observation.provenanceRef());
    }

    public void requireSource(String sourceId, ProspectiveObservation.Type type, String securityKey,
                              String ticker, String permissionRef, String provenanceRef) {
        Grant grant = grants.get(sourceId);
        if (grant == null || !grant.types().contains(type)
                || !grant.permissionRef().equals(permissionRef)
                || !grant.provenanceRef().equals(provenanceRef)
                || !ticker.equals(grant.securities().get(securityKey))) {
            throw new IllegalArgumentException("Collection rights or security mapping are unverified");
        }
    }

    public record Grant(String permissionRef, String provenanceRef,
                        Set<ProspectiveObservation.Type> types, Map<String, String> securities) {
        public Grant {
            if (permissionRef == null || permissionRef.isBlank() || provenanceRef == null
                    || provenanceRef.isBlank() || types == null || types.isEmpty()
                    || securities == null || securities.isEmpty())
                throw new IllegalArgumentException("Incomplete source permission grant");
            types = Set.copyOf(types);
            securities = Map.copyOf(securities);
        }
    }
}
