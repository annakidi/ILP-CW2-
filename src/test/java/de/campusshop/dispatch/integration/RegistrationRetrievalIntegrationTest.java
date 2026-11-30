package de.campusshop.dispatch.integration;

import com.fasterxml.jackson.databind.ObjectMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class RegistrationRetrievalIntegrationTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private ObjectMapper objectMapper;
    @Autowired
    private ShipmentRepository shipments;   // the in-memory stand-in for the DynamoDB table
    @Autowired
    private ManifestArchive archive;        // the in-memory stand-in for the S3 bucket

    /** Odd spacing and an unknown field on purpose: a re-serialised DTO could never match these bytes. */
    private static String manifest(String manifestNo, String carrierId, String parcelsJson) {
        return """
                { "manifestNo" : "%s",
                  "carrier" : {"carrierId":"%s","name":"Test Carrier","contactEmail":"test@example.com"},
                  "dispatchDate":"2026-11-30",
                  "originWarehouse":"Edinburgh",
                  "carrierInternalNotes":"keep me",
                  "parcels": %s }
                """.formatted(manifestNo, carrierId, parcelsJson);
    }

    private static final String TWO_RATED = """
            [{"tariffCode":"TRF-1","weightKg":2.5},{"tariffCode":"TRF-2","weightKg":0.8}]""";

    private String register(String body) throws Exception {
        String response = mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return objectMapper.readTree(response).get("shipmentRef").asText();
    }

    @Test
    void registerThenRetrieve_archivedManifestAndShipmentItemAreCorrect() throws Exception {
        String manifestNo = UUID.randomUUID().toString();
        String carrierId = UUID.randomUUID().toString();
        String body = manifest(manifestNo, carrierId, TWO_RATED);

        String shipmentRef = register(body);

        // the shipment item as stored in the index
        ShipmentItem item = shipments.get(shipmentRef).orElseThrow();
        assertThat(item.manifestNo()).isEqualTo(manifestNo);
        assertThat(item.carrierId()).isEqualTo(carrierId);
        assertThat(item.dispatchDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(item.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(item.parcelCount()).isEqualTo(2);
        assertThat(item.totalCharge()).isEqualByComparingTo("16.99");   // 8.25 + 8.74
        assertThat(item.manifestKey()).isEqualTo("manifests/" + carrierId + "/" + shipmentRef + ".json");

        // the archived manifest: byte-for-byte what was posted, unknown field included
        byte[] archived = archive.fetch(item.manifestKey()).orElseThrow();
        assertThat(archived).isEqualTo(body.getBytes(StandardCharsets.UTF_8));
        assertThat(new String(archived, StandardCharsets.UTF_8)).contains("carrierInternalNotes");

        // and the same data through the public read endpoints
        mvc.perform(get("/shipments/" + shipmentRef))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.manifestNo").value(manifestNo))
                .andExpect(jsonPath("$.manifestKey").value(item.manifestKey()))
                .andExpect(jsonPath("$.totalCharge").value(16.99));
        mvc.perform(get("/shipments/" + shipmentRef + "/manifest"))
                .andExpect(status().isOk())
                .andExpect(content().bytes(body.getBytes(StandardCharsets.UTF_8)));
        mvc.perform(get("/carriers/" + carrierId + "/shipments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].shipmentRef", hasItem(shipmentRef)));
    }

    @Test
    void unknownTariffIsUnratedButTheShipmentIsStillRegisteredAndArchived() throws Exception {
        String carrierId = UUID.randomUUID().toString();
        String body = manifest(UUID.randomUUID().toString(), carrierId,
                "[{\"tariffCode\":\"TRF-1\",\"weightKg\":2.5},{\"tariffCode\":\"TRF-9999\",\"weightKg\":1.0}]");

        String response = mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parcelCount").value(2))
                .andExpect(jsonPath("$.totalCharge").value(8.25))              // only the rated parcel counts
                .andExpect(jsonPath("$.parcels[0].rating").value("RATED"))
                .andExpect(jsonPath("$.parcels[1].rating").value("UNRATED"))
                .andExpect(jsonPath("$.parcels[1].charge").value(nullValue()))
                .andExpect(jsonPath("$.parcels[1].serviceName").value(nullValue()))
                .andExpect(jsonPath("$.parcels[1].baseFee").value(nullValue()))
                .andReturn().getResponse().getContentAsString();

        String shipmentRef = objectMapper.readTree(response).get("shipmentRef").asText();
        ShipmentItem item = shipments.get(shipmentRef).orElseThrow();
        assertThat(item.parcelCount()).isEqualTo(2);
        assertThat(item.totalCharge()).isEqualByComparingTo("8.25");
        assertThat(archive.fetch(item.manifestKey())).isPresent();
    }

    @Test
    void manifestWithOnlyUnknownTariffsHasAZeroTotal() throws Exception {
        String body = manifest(UUID.randomUUID().toString(), UUID.randomUUID().toString(),
                "[{\"tariffCode\":\"NOPE-1\",\"weightKg\":1.0}]");

        String shipmentRef = register(body);

        assertThat(shipments.get(shipmentRef).orElseThrow().totalCharge()).isEqualByComparingTo("0");
    }

    @Test
    void duplicateManifestNoIsRejectedAndLeavesExactlyOneShipment() throws Exception {
        String manifestNo = UUID.randomUUID().toString();
        String carrierId = UUID.randomUUID().toString();
        String body = manifest(manifestNo, carrierId, TWO_RATED);

        register(body);

        mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_MANIFEST"));

        assertThat(shipments.listByCarrier(carrierId)).hasSize(1);
    }

    @Test
    void deleteRemovesTheShipmentItemAndTheArchivedManifest() throws Exception {
        String carrierId = UUID.randomUUID().toString();
        String shipmentRef = register(manifest(UUID.randomUUID().toString(), carrierId, TWO_RATED));
        String manifestKey = shipments.get(shipmentRef).orElseThrow().manifestKey();

        mvc.perform(delete("/shipments/" + shipmentRef)).andExpect(status().isNoContent());

        assertThat(shipments.get(shipmentRef)).isEmpty();
        assertThat(archive.fetch(manifestKey)).isEmpty();
    }
}
