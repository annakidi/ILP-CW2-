package de.campusshop.dispatch.service;
import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ShipmentRegistrationServiceTest {

    private static final String MANIFEST_NO = "MAN-001";

    @Mock
    private ShipmentRepository shipments;

    @Mock
    private ManifestArchive archive;

    @Mock
    private TariffClient tariffClient;

    private ShipmentRegistrationService service;

    private final Clock clock = Clock.fixed(
            Instant.parse("2026-11-20T09:15:00Z"),
            ZoneOffset.UTC
    );

    @BeforeEach
    void setUp() {
        service = new ShipmentRegistrationService(
                shipments,
                archive,
                tariffClient,
                new ChargeCalculator(),
                new ManifestMapper(),
                clock
        );
    }


    @Test
    void registersArchivesAndIndexesAShipment() {

        DispatchManifest manifest = createManifest(
                new ParcelDto("TRF-1", new BigDecimal("2.5")),
                new ParcelDto("TRF-2", new BigDecimal("0.8"))
        );

        Tariff tariff1 = new Tariff(
                "TRF-1",
                "Standard",
                new BigDecimal("4.50"),
                new BigDecimal("1.20"),
                new BigDecimal("0.10")
        );

        Tariff tariff2 = new Tariff(
                "TRF-2",
                "Express",
                new BigDecimal("6.00"),
                new BigDecimal("2.00"),
                new BigDecimal("0.15")
        );

        when(tariffClient.findTariff("TRF-1"))
                .thenReturn(Optional.of(tariff1));

        when(tariffClient.findTariff("TRF-2"))
                .thenReturn(Optional.of(tariff2));

        byte[] raw = "{}".getBytes(StandardCharsets.UTF_8);

        ShipmentRecord record = service.register(manifest, raw);


        assertThat(record.manifestNo())
                .isEqualTo(MANIFEST_NO);

        assertThat(record.parcelCount())
                .isEqualTo(2);

        assertThat(record.totalCharge())
                .isEqualByComparingTo("16.99");


        assertThat(record.parcels()).hasSize(2);

        assertThat(record.parcels().get(0).charge())
                .isEqualByComparingTo("8.25");

        assertThat(record.parcels().get(1).charge())
                .isEqualByComparingTo("8.74");

        assertThat(record.parcels().get(0).rating())
                .isEqualTo(Rating.RATED);

        assertThat(record.parcels().get(1).rating())
                .isEqualTo(Rating.RATED);


        assertThat(record.registeredAt())
                .isEqualTo(Instant.parse("2026-11-20T09:15:00Z"));


        verify(archive).archive(anyString(), eq(raw));


        verify(shipments).put(any(ShipmentItem.class));
    }

    @Test
    void unknownTariffLeavesTheParcelUnrated() {

        DispatchManifest manifest = createManifest(
                new ParcelDto("TRF-1", new BigDecimal("2.5")),
                new ParcelDto("TRF-404", new BigDecimal("1.0"))
        );

        Tariff tariff = new Tariff(
                "TRF-1",
                "Standard",
                new BigDecimal("4.50"),
                new BigDecimal("1.20"),
                new BigDecimal("0.10")
        );

        when(tariffClient.findTariff("TRF-1"))
                .thenReturn(Optional.of(tariff));

        when(tariffClient.findTariff("TRF-404"))
                .thenReturn(Optional.empty());

        byte[] raw = "{}".getBytes(StandardCharsets.UTF_8);

        ShipmentRecord record = service.register(manifest, raw);


        assertThat(record.parcelCount())
                .isEqualTo(2);
        assertThat(record.parcels()).hasSize(2);
        assertThat(record.totalCharge())
                .isEqualByComparingTo("8.25");

        assertThat(record.parcels().get(0).rating())
                .isEqualTo(Rating.RATED);

        assertThat(record.parcels().get(1).rating())
                .isEqualTo(Rating.UNRATED);

        var unrated = record.parcels().get(1);

        assertThat(unrated.serviceName()).isNull();
        assertThat(unrated.baseFee()).isNull();
        assertThat(unrated.pricePerKg()).isNull();
        assertThat(unrated.fuelSurchargeRate()).isNull();
        assertThat(unrated.charge()).isNull();
    }

    @Test
    void duplicateManifestIsRejectedBeforeAnythingIsWritten() {

        DispatchManifest manifest = createManifest(
                new ParcelDto("TRF-1", new BigDecimal("2.5"))
        );

        when(shipments.manifestExists(MANIFEST_NO))
                .thenReturn(true);

        byte[] raw = "{}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(
                () -> service.register(manifest, raw)
        )
                .isInstanceOf(DuplicateManifestException.class);

        verify(archive, never())
                .archive(anyString(), any());

        verify(shipments, never())
                .put(any(ShipmentItem.class));

        verify(archive, never())
                .remove(anyString());

        verifyNoInteractions(tariffClient);
    }

    @Test
    void failedIndexWriteRemovesTheArchivedManifest() {

        DispatchManifest manifest = createManifest(
                new ParcelDto("TRF-1", new BigDecimal("2.5"))
        );

        Tariff tariff = new Tariff(
                "TRF-1",
                "Standard",
                new BigDecimal("4.50"),
                new BigDecimal("1.20"),
                new BigDecimal("0.10")
        );

        when(tariffClient.findTariff("TRF-1"))
                .thenReturn(Optional.of(tariff));

        RuntimeException databaseException =
                new RuntimeException("Database unavailable");

        doThrow(databaseException)
                .when(shipments)
                .put(any(ShipmentItem.class));

        byte[] raw = "{}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(
                () -> service.register(manifest, raw)
        )
                .isSameAs(databaseException);

        ArgumentCaptor<String> keyCaptor =
                ArgumentCaptor.forClass(String.class);

        verify(archive).archive(
                keyCaptor.capture(),
                eq(raw)
        );

        String archivedKey = keyCaptor.getValue();

        verify(archive).remove(archivedKey);

        verify(shipments).put(any(ShipmentItem.class));
    }

    private DispatchManifest createManifest(ParcelDto... parcels) {

        return new DispatchManifest(
                MANIFEST_NO,
                new CarrierDto(
                        "CARRIER-1",
                        "Test Carrier",
                        "carrier@example.com"
                ),
                LocalDate.of(2026, 11, 20),
                "WAREHOUSE-1",
                List.of(parcels)
        );
    }
}