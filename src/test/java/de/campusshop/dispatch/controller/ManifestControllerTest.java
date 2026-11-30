package de.campusshop.dispatch.controller;

import com.fasterxml.jackson.core.JsonParseException;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.exc.MismatchedInputException;
import de.campusshop.dispatch.config.ClockConfig;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.exception.ManifestValidationException;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.service.ManifestReader;
import de.campusshop.dispatch.service.ShipmentRegistrationService;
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

import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ManifestController.class)
@Import(ClockConfig.class) // ProblemReportAdvice needs a Clock bean
class ManifestControllerTest {

    private static final String BODY = "{\"manifestNo\":\"M-1\"}";

    @Autowired
    private MockMvc mvc;

    @MockitoBean
    private ManifestReader reader;

    @MockitoBean
    private ShipmentRegistrationService registration;

    private static DispatchManifest manifest() {
        return new DispatchManifest("M-1", new CarrierDto("C-1", "Carrier", "c@example.com"),
                LocalDate.of(2026, 11, 30), "Edinburgh", List.of(new ParcelDto("TRF-1", new BigDecimal("2.5"))));
    }

    private static ShipmentRecord record() {
        return new ShipmentRecord("ref-1", "M-1", "C-1", LocalDate.of(2026, 11, 30),
                Instant.parse("2026-11-30T10:00:00Z"), ShipmentState.REGISTERED, 1, new BigDecimal("8.25"),
                "manifests/C-1/ref-1.json",
                List.of(new ParcelCharge(1, "TRF-1", "Standard", new BigDecimal("2.5"), new BigDecimal("4.50"),
                        new BigDecimal("1.20"), new BigDecimal("0.10"), new BigDecimal("8.25"), Rating.RATED)));
    }

    private org.springframework.test.web.servlet.ResultActions postBody() throws Exception {
        return mvc.perform(post("/dispatch/manifests").contentType(MediaType.APPLICATION_JSON).content(BODY));
    }

    @Test
    void validManifestReturns201WithTheRecordAndForwardsTheRawBytes() throws Exception {
        when(reader.read(any(byte[].class))).thenReturn(manifest());
        when(registration.register(eq(manifest()), any(byte[].class))).thenReturn(record());

        postBody()
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.shipmentRef").value("ref-1"))
                .andExpect(jsonPath("$.totalCharge").value(8.25))
                .andExpect(jsonPath("$.registeredAt").value("2026-11-30T10:00:00Z"))
                .andExpect(jsonPath("$.parcels[0].rating").value("RATED"));

        verify(registration).register(eq(manifest()), aryEq(BODY.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void validationFailureReturns400AndNothingIsRegistered() throws Exception {
        when(reader.read(any(byte[].class)))
                .thenThrow(new ManifestValidationException(List.of("carrier.carrierId: must not be blank")));

        postBody()
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.violations[0]").value("carrier.carrierId: must not be blank"))
                .andExpect(jsonPath("$.path").value("/dispatch/manifests"));

        verifyNoInteractions(registration);
    }

    @Test
    void wrongFieldTypeReturns400ValidationFailed() throws Exception {
        when(reader.read(any(byte[].class)))
                .thenThrow(MismatchedInputException.from((JsonParser) null, String.class, "bad type"));

        postBody()
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("VALIDATION_FAILED"));
    }

    @Test
    void unreadableJsonReturns400Malformed() throws Exception {
        when(reader.read(any(byte[].class))).thenThrow(new JsonParseException((JsonParser) null, "Unexpected end"));

        postBody()
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errorCode").value("MALFORMED_MANIFEST"));
    }

    @Test
    void duplicateManifestReturns409() throws Exception {
        when(reader.read(any(byte[].class))).thenReturn(manifest());
        when(registration.register(any(), any())).thenThrow(new DuplicateManifestException("M-1"));

        postBody()
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.errorCode").value("DUPLICATE_MANIFEST"));
    }

    @Test
    void unexpectedFailureReturns500WithoutLeakingTheMessage() throws Exception {
        when(reader.read(any(byte[].class))).thenReturn(manifest());
        when(registration.register(any(), any())).thenThrow(new RuntimeException("secret internal detail"));

        postBody()
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("Unexpected server error"));
    }

    @Test
    void nonJsonContentTypeIsRejectedWith415() throws Exception {
        mvc.perform(post("/dispatch/manifests").contentType(MediaType.TEXT_PLAIN).content(BODY))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.errorCode").value("REQUEST_REJECTED"));
    }

    @Test
    void getOnTheManifestEndpointIsRejectedWith405() throws Exception {
        mvc.perform(get("/dispatch/manifests"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.errorCode").value("REQUEST_REJECTED"));
    }
}
