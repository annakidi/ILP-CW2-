
package de.campusshop.dispatch.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import static org.hamcrest.Matchers.hasItem;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "tariff-service.mode=simulation")
@ActiveProfiles("inmemory")
@AutoConfigureMockMvc
class ShipmentApiIntegrationTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    // Reusable valid manifest
    private String validManifest(String manifestNo, String carrierId) {
        return """
            {
              "manifestNo": "%s",
              "carrier": {
                "carrierId": "%s",
                "name": "Test Carrier",
                "contactEmail": "test@example.com"
              },
              "dispatchDate": "2026-11-30",
              "originWarehouse": "Edinburgh",
              "parcels": [
                {
                  "tariffCode": "TRF-1",
                  "weightKg": 2.5
                }
              ]
            }
            """.formatted(manifestNo, carrierId);
    }

    private void expectInvalidManifest(String manifest) throws Exception {
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manifest))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode")
                        .value("VALIDATION_FAILED"));
    }

    private ObjectNode manifestNode(String manifest) throws Exception {
        return (ObjectNode) objectMapper.readTree(manifest);
    }

    @Test
    void healthIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk());
    }

    @Test
    void registerReadListAndDelete() throws Exception {

        String manifestNo =
                "11111111-1111-4111-8111-111111111111";

        String carrierId =
                "22222222-2222-4222-8222-222222222222";

        String manifest = validManifest(manifestNo, carrierId);

        ObjectNode manifestWithUnknownField = manifestNode(manifest);

        manifestWithUnknownField.put(
                "carrierInternalNotes",
                "Internal test notes"
        );

        manifest = objectMapper.writeValueAsString(manifestWithUnknownField);

        String response = mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manifest))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parcels[0].charge")
                        .value(8.25))
                .andExpect(jsonPath("$.totalCharge")
                        .value(8.25))
                .andExpect(jsonPath("$.parcels[0].rating")
                        .value("RATED"))
                .andReturn()
                .getResponse()
                .getContentAsString();


        JsonNode result = objectMapper.readTree(response);
        String shipmentRef = result.get("shipmentRef").asText();


        mvc.perform(get("/shipments/" + shipmentRef))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.manifestNo")
                        .value(manifestNo));

        mvc.perform(get("/shipments/" + shipmentRef + "/manifest"))
                .andExpect(status().isOk())
                .andExpect(content().json(manifest));

        mvc.perform(get("/carriers/" + carrierId + "/shipments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[*].shipmentRef",
                        hasItem(shipmentRef)));

        mvc.perform(delete("/shipments/" + shipmentRef))
                .andExpect(status().isNoContent());

        mvc.perform(get("/shipments/" + shipmentRef))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode")
                        .value("SHIPMENT_NOT_FOUND"));
    }

    //Invalid manifests
    @Test
    void invalidManifestsAreRejected() throws Exception {

        String manifest = validManifest(
                "33333333-3333-4333-8333-333333333333",
                "44444444-4444-4444-8444-444444444444"
        );

        ObjectNode missingCarrierId = manifestNode(manifest);

        ((ObjectNode) missingCarrierId.get("carrier"))
                .remove("carrierId");

        expectInvalidManifest(
                objectMapper.writeValueAsString(missingCarrierId)
        );


        ObjectNode invalidEmail = manifestNode(manifest);

        ((ObjectNode) invalidEmail.get("carrier"))
                .put("contactEmail", "not-an-email");

        expectInvalidManifest(
                objectMapper.writeValueAsString(invalidEmail)
        );

        ObjectNode emptyParcels = manifestNode(manifest);

        emptyParcels.putArray("parcels");

        expectInvalidManifest(
                objectMapper.writeValueAsString(emptyParcels)
        );

        ObjectNode zeroWeight = manifestNode(manifest);

        ((ObjectNode) zeroWeight.withArray("parcels").get(0))
                .put("weightKg", 0);

        expectInvalidManifest(
                objectMapper.writeValueAsString(zeroWeight)
        );

        ObjectNode negativeWeight = manifestNode(manifest);

        ((ObjectNode) negativeWeight.withArray("parcels").get(0))
                .put("weightKg", -1);

        expectInvalidManifest(
                objectMapper.writeValueAsString(negativeWeight)
        );
    }

    @Test
    void duplicateManifestIsAConflict() throws Exception {

        String manifest = validManifest(
                "55555555-5555-4555-8555-555555555555",
                "66666666-6666-4666-8666-666666666666"
        );

        // First registration
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manifest))
                .andExpect(status().isCreated());

        // Second registration should fail
        mvc.perform(post("/dispatch/manifests")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(manifest))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode")
                        .value("DUPLICATE_MANIFEST"));
    }
}
