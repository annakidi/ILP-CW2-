package de.campusshop.dispatch.mapper;

import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.model.RatedParcel;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ManifestMapperTest {

    private final ManifestMapper mapper = new ManifestMapper();

    private static final Tariff STANDARD = new Tariff("TRF-1", "Standard",
            new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"));

    private static final ShipmentItem ITEM = new ShipmentItem("ref-1", "M-1", "C-1",
            LocalDate.of(2026, 11, 30), Instant.parse("2026-11-30T10:00:00Z"),
            ShipmentState.REGISTERED, 2, new BigDecimal("8.25"), "manifests/C-1/ref-1.json");

    @Test
    void toTariffCopiesEveryPricingField() {
        TariffResponse response = new TariffResponse("TRF-1", "Standard",
                new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"), 3);

        Tariff tariff = mapper.toTariff(response);

        assertThat(tariff.code()).isEqualTo("TRF-1");
        assertThat(tariff.serviceName()).isEqualTo("Standard");
        assertThat(tariff.baseFee()).isEqualByComparingTo("4.50");
        assertThat(tariff.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(tariff.fuelSurchargeRate()).isEqualByComparingTo("0.10");
    }

    @Test
    void ratedParcelCarriesTariffAndCharge() {
        RatedParcel rated = new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), STANDARD, new BigDecimal("8.25"));

        ParcelCharge charge = mapper.toParcelCharge(rated);

        assertThat(charge.parcelNo()).isEqualTo(1);
        assertThat(charge.tariffCode()).isEqualTo("TRF-1");
        assertThat(charge.serviceName()).isEqualTo("Standard");
        assertThat(charge.weightKg()).isEqualByComparingTo("2.5");
        assertThat(charge.baseFee()).isEqualByComparingTo("4.50");
        assertThat(charge.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(charge.fuelSurchargeRate()).isEqualByComparingTo("0.10");
        assertThat(charge.charge()).isEqualByComparingTo("8.25");
        assertThat(charge.rating()).isEqualTo(Rating.RATED);
    }

    @Test
    void unratedParcelHasNullTariffFieldsAndNullCharge() {
        RatedParcel unrated = new RatedParcel(2, "TRF-404", new BigDecimal("1.0"), null, null);

        ParcelCharge charge = mapper.toParcelCharge(unrated);

        assertThat(charge.parcelNo()).isEqualTo(2);
        assertThat(charge.tariffCode()).isEqualTo("TRF-404");
        assertThat(charge.weightKg()).isEqualByComparingTo("1.0");
        assertThat(charge.rating()).isEqualTo(Rating.UNRATED);
        assertThat(charge.serviceName()).isNull();
        assertThat(charge.baseFee()).isNull();
        assertThat(charge.pricePerKg()).isNull();
        assertThat(charge.fuelSurchargeRate()).isNull();
        assertThat(charge.charge()).isNull();
    }

    @Test
    void toRecordCopiesTheItemAndKeepsParcelOrder() {
        List<RatedParcel> parcels = List.of(
                new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), STANDARD, new BigDecimal("8.25")),
                new RatedParcel(2, "TRF-404", new BigDecimal("1.0"), null, null));

        ShipmentRecord record = mapper.toRecord(ITEM, parcels);

        assertThat(record.shipmentRef()).isEqualTo("ref-1");
        assertThat(record.manifestNo()).isEqualTo("M-1");
        assertThat(record.carrierId()).isEqualTo("C-1");
        assertThat(record.dispatchDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(record.registeredAt()).isEqualTo(Instant.parse("2026-11-30T10:00:00Z"));
        assertThat(record.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.totalCharge()).isEqualByComparingTo("8.25");
        assertThat(record.manifestKey()).isEqualTo("manifests/C-1/ref-1.json");

        assertThat(record.parcels()).hasSize(2);
        assertThat(record.parcels().get(0).rating()).isEqualTo(Rating.RATED);
        assertThat(record.parcels().get(1).rating()).isEqualTo(Rating.UNRATED);
    }

    @Test
    void toSummaryCopiesEveryItemField() {
        ShipmentSummary summary = mapper.toSummary(ITEM);

        assertThat(summary.shipmentRef()).isEqualTo("ref-1");
        assertThat(summary.manifestNo()).isEqualTo("M-1");
        assertThat(summary.carrierId()).isEqualTo("C-1");
        assertThat(summary.dispatchDate()).isEqualTo(LocalDate.of(2026, 11, 30));
        assertThat(summary.registeredAt()).isEqualTo(Instant.parse("2026-11-30T10:00:00Z"));
        assertThat(summary.state()).isEqualTo(ShipmentState.REGISTERED);
        assertThat(summary.parcelCount()).isEqualTo(2);
        assertThat(summary.totalCharge()).isEqualByComparingTo("8.25");
        assertThat(summary.manifestKey()).isEqualTo("manifests/C-1/ref-1.json");
    }
}
