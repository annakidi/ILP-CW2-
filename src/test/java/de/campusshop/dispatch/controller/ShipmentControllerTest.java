package de.campusshop.dispatch.controller;

import de.campusshop.dispatch.config.ClockConfig;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.service.ShipmentQueryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ShipmentController.class)
@Import(ClockConfig.class)
class ShipmentControllerTest {

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ShipmentQueryService queries;

    private static ShipmentSummary summary(String ref, String date) {
        return new ShipmentSummary(ref, "M-" + ref, "C-1", LocalDate.parse(date),
                Instant.parse("2026-11-30T10:00:00Z"), ShipmentState.REGISTERED, 2, new BigDecimal("16.99"),
                "manifests/C-1/" + ref + ".json");
    }

    @Test
    void getShipmentReturnsTheSummaryWithoutParcels() throws Exception {
        when(queries.find("ref-1")).thenReturn(summary("ref-1", "2026-11-30"));

        mvc.perform(get("/shipments/ref-1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.shipmentRef").value("ref-1"))
                .andExpect(jsonPath("$.manifestNo").value("M-ref-1"))
                .andExpect(jsonPath("$.state").value("REGISTERED"))
                .andExpect(jsonPath("$.totalCharge").value(16.99))
                .andExpect(jsonPath("$.manifestKey").value("manifests/C-1/ref-1.json"))
                .andExpect(jsonPath("$.parcels").doesNotExist());
    }

    @Test
    void getUnknownShipmentReturns404() throws Exception {
        when(queries.find("nope")).thenThrow(new ShipmentNotFoundException("nope"));

        mvc.perform(get("/shipments/nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"))
                .andExpect(jsonPath("$.path").value("/shipments/nope"));
    }

    @Test
    void getManifestReturnsTheArchivedBytesAsJson() throws Exception {
        byte[] raw = "{ \"manifestNo\" : \"M-1\", \"carrierInternalNotes\":\"x\" }".getBytes(StandardCharsets.UTF_8);
        when(queries.manifest("ref-1")).thenReturn(raw);

        mvc.perform(get("/shipments/ref-1/manifest"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(content().bytes(raw));
    }

    @Test
    void getManifestOfUnknownShipmentReturns404() throws Exception {
        when(queries.manifest("nope")).thenThrow(new ShipmentNotFoundException("nope"));

        mvc.perform(get("/shipments/nope/manifest"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
    }

    @Test
    void carrierListingKeepsTheServiceOrder() throws Exception {
        when(queries.listByCarrier("C-1")).thenReturn(List.of(summary("a", "2026-11-01"), summary("b", "2026-11-02")));

        mvc.perform(get("/carriers/C-1/shipments"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].shipmentRef").value("a"))
                .andExpect(jsonPath("$[1].shipmentRef").value("b"));
    }

    @Test
    void carrierWithoutShipmentsReturnsAnEmptyArray() throws Exception {
        when(queries.listByCarrier("C-9")).thenReturn(List.of());

        mvc.perform(get("/carriers/C-9/shipments"))
                .andExpect(status().isOk())
                .andExpect(content().json("[]"));
    }

    @Test
    void deleteReturns204() throws Exception {
        mvc.perform(delete("/shipments/ref-1"))
                .andExpect(status().isNoContent());

        verify(queries).delete("ref-1");
    }

    @Test
    void deleteUnknownShipmentReturns404() throws Exception {
        doThrow(new ShipmentNotFoundException("nope")).when(queries).delete("nope");

        mvc.perform(delete("/shipments/nope"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.errorCode").value("SHIPMENT_NOT_FOUND"));
    }
}
