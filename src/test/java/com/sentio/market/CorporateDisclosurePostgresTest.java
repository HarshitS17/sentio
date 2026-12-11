package com.sentio.market;

import com.sentio.controller.CorporateEventController;
import com.sentio.repository.ProspectiveObservationStore;
import io.r2dbc.spi.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.r2dbc.core.DatabaseClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.Map;
import java.util.Set;
import static com.sentio.market.CorporateEventSourceRegistry.Use.*;
import static io.r2dbc.spi.ConnectionFactoryOptions.*;
import static org.assertj.core.api.Assertions.*;

@Testcontainers(disabledWithoutDocker=true)
class CorporateDisclosurePostgresTest {
    private static final String SOURCE="FIXTURE_RELIANCE", RIGHTS="fixture-ownership-v1";
    private static final String HOME="https://fixture.invalid/disclosures";

    private CorporateEventIngestionService.Disclosure filing(String source,String url,String title,String isin) {
        return new CorporateEventIngestionService.Disclosure(source,"doc-1",url,"RELIANCE",isin,
                title,null,"2020-05-01T19:00:00+05:30",null,null);
    }

    @Test void importsRevisionsAndServesOnlyVisibleRows() throws Exception {
        try (var pg=new PostgreSQLContainer<>("postgres:16-alpine")) {
            pg.start();
            Flyway.configure().dataSource(pg.getJdbcUrl(),pg.getUsername(),pg.getPassword()).load().migrate();
            var db=DatabaseClient.create(ConnectionFactories.get(ConnectionFactoryOptions.builder()
                    .option(DRIVER,"postgresql").option(HOST,pg.getHost()).option(PORT,pg.getFirstMappedPort())
                    .option(USER,pg.getUsername()).option(PASSWORD,pg.getPassword()).option(DATABASE,pg.getDatabaseName()).build()));
            var displayUses = Set.of(COLLECT, RETAIN, PROCESS, DISPLAY_IN_RESEARCH_API);
            var source=new CorporateEventSourceRegistry.Source(SOURCE,HOME,"RELIANCE","OFFLINE_FIXTURE",RIGHTS,displayUses,Set.of("RELIANCE"),HOME,"Sentio");
            var exchange=new CorporateEventSourceRegistry.Source("FIXTURE_EXCHANGE",HOME,null,"OFFLINE_FIXTURE",RIGHTS,Set.of(COLLECT, RETAIN, PROCESS),Set.of("RELIANCE"),HOME,"Sentio");
            var registry=new CorporateEventSourceRegistry(Map.of(SOURCE,source,exchange.id(),exchange));
            var grant=new ProspectiveSourcePermissions.Grant(RIGHTS,HOME,Set.of(ProspectiveObservation.Type.CORPORATE_ACTION),
                    Map.of("NSE_EQ|INE002A01018","RELIANCE"));
            var store=new ProspectiveObservationStore(db,new ProspectiveSourcePermissions(Map.of(SOURCE,grant)));
            var service=new CorporateEventIngestionService(new NseSecurityCatalog(),registry,store,new FinancialEventClassifier(),db);
            var first=filing(SOURCE,HOME+"/1","Outcome of Board Meeting",null);
            var original=service.ingest(first).block();
            assertThat(original.inserted()).isTrue();
            assertThat(service.ingest(first).block().inserted()).isFalse();
            assertThat(service.ingest(filing(SOURCE,HOME+"/1","Dividend announced",null)).block().inserted()).isTrue();
            assertThat(service.ingest(first).block().observationId()).isEqualTo(original.observationId());
            assertThatThrownBy(()->service.ingest(filing(SOURCE,"https://thirdparty.invalid/news","TCS wins tender",null)).block())
                    .hasMessageContaining("document URL");
            assertThatThrownBy(()->service.ingest(filing(exchange.id(),HOME+"/1","Statement",null)).block()).hasMessageContaining("ISIN");
            assertThatThrownBy(()->service.ingest(filing(source.id(),HOME+"/1","Statement","INE467B01029")).block()).hasMessageContaining("ISIN");
            assertThatThrownBy(()->service.ingest(filing(exchange.id(),HOME+"/1","Statement","INE002A01018")).block()).hasMessageContaining("rights");
            assertThatThrownBy(()->new CorporateEventSourceRegistry().requireApproved("RELIANCE_IR")).hasMessageContaining("rights");
            var checksum = new CorporateEventIngestionService.Disclosure(SOURCE,"doc-1",HOME+"/1",null,null,
                    "Outcome of Board Meeting",null,null,"a".repeat(64),null);
            assertThatThrownBy(() -> service.ingest(checksum).block()).hasMessageContaining("checksum retention");
            var processingUnapproved = new CorporateEventSourceRegistry.Source(SOURCE,HOME,"RELIANCE","OFFLINE_FIXTURE",
                    RIGHTS,Set.of(COLLECT,RETAIN),Set.of("RELIANCE"),HOME,"Sentio");
            assertThatThrownBy(() -> new CorporateEventSourceRegistry(Map.of(SOURCE,processingUnapproved)).requireApproved(SOURCE))
                    .hasMessageContaining("processing");
            var outsideGrant = new CorporateEventIngestionService.Disclosure(exchange.id(),"doc-2",HOME+"/2",
                    "TCS","INE467B01029","Outcome of Board Meeting",null,null,null,null);
            assertThatThrownBy(() -> service.ingest(outsideGrant).block()).hasMessageContaining("outside reviewed source grant");
            assertThat(store.count().block()).isEqualTo(2L);
            assertThat(db.sql("SELECT bool_and(first_seen_at=ingested_at AND source_event_at<ingested_at) ok FROM prospective_observations")
                    .map((r,m)->r.get("ok",Boolean.class)).one().block()).isTrue();
            var http=WebTestClient.bindToController(new CorporateEventController(db,registry)).build();
            String url="/api/research/corporate-events?symbol=RELIANCE";
            http.get().uri(url).exchange().expectStatus().isOk().expectBody().json("[]");
            http.get().uri(url+"&fixtures=true&asOf=2021-01-01T00:00:00Z").exchange().expectBody().json("[]");
            http.get().uri(url+"&fixtures=true&limit=1").exchange().expectStatus().isOk().expectBody()
                    .jsonPath("$.length()").isEqualTo(1).jsonPath("$[0].classification").isEqualTo("DIVIDEND")
                    .jsonPath("$[0].supersedes_id").isEqualTo(original.observationId())
                    .jsonPath("$[0].provenance_kind").isEqualTo("SYNTHETIC");
            http.get().uri(url+"&fixtures=true&limit=1&offset=1").exchange().expectBody()
                    .jsonPath("$[0].classification").isEqualTo("BOARD_MEETING");
            http.get().uri(url.replace("RELIANCE","TCS")+"&fixtures=true").exchange().expectBody().json("[]");
            http.get().uri(url+"&limit=101").exchange().expectStatus().isBadRequest();
            String r2dbcUrl = "r2dbc:postgresql://" + pg.getUsername() + ":" + pg.getPassword()
                    + "@" + pg.getHost() + ":" + pg.getFirstMappedPort() + "/" + pg.getDatabaseName();
            String[] arguments = {"--fixture","research/fixtures/corporate-events/reliance.synthetic.jsonl"};
            CorporateDisclosureImport.run(arguments,r2dbcUrl);
            CorporateDisclosureImport.run(arguments,r2dbcUrl);
            assertThat(store.count().block()).isEqualTo(4L);
            assertThat(db.sql("SELECT count(*) n FROM prospective_observations WHERE source_record_id LIKE '%synthetic-001' AND source_event_at IS NULL")
                    .map((r,m)->r.get("n",Long.class)).one().block()).isEqualTo(2L);
            // An explicitly identified new source revision can restore a previously seen title.
            var restored = new CorporateEventIngestionService.Disclosure(SOURCE,first.documentId(),first.documentUrl(),
                    first.symbol(),first.isin(),first.title(),null,first.publishedAt(),null,"revision-3");
            var restoredId = service.ingest(restored).block();
            assertThat(restoredId.inserted()).isTrue();
            assertThat(service.ingest(restored).block().inserted()).isFalse();
            assertThatThrownBy(() -> db.sql("UPDATE corporate_disclosure_details SET event_title='changed' WHERE observation_id=:id")
                    .bind("id",restoredId.observationId()).fetch().rowsUpdated().block()).hasMessageContaining("append-only");
            // Exercise a valid exchange identifier whose grant permits local processing only.
            var localStore = new ProspectiveObservationStore(db,new ProspectiveSourcePermissions(Map.of(exchange.id(),grant)));
            var localService = new CorporateEventIngestionService(new NseSecurityCatalog(),registry,localStore,new FinancialEventClassifier(),db);
            assertThat(localService.ingest(filing(exchange.id(),HOME+"/1","Outcome of Board Meeting","INE002A01018")).block().inserted()).isTrue();
            http.get().uri(url+"&fixtures=true").exchange().expectBody().jsonPath("$.length()").isEqualTo(5)
                    .jsonPath("$[0].source_revision").isEqualTo("revision-3").jsonPath("$[0].isin").isEqualTo("INE002A01018");
            assertThat(db.sql("SELECT count(*) n FROM prospective_observations JOIN corporate_disclosure_details USING(observation_id)")
                    .map((r,m)->r.get("n",Long.class)).one().block()).isEqualTo(6L);
            http.get().uri(url.replace("RELIANCE","UNKNOWN")).exchange().expectStatus().isBadRequest();
        }
    }
}
