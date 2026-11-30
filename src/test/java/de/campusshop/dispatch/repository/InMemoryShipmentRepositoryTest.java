package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

/** The inmemory fake must behave like the DynamoDB one, including the listing order. */
class InMemoryShipmentRepositoryTest {

    private final InMemoryShipmentRepository repository = new InMemoryShipmentRepository();

    private static ShipmentItem item(String ref, String manifestNo, String carrier, String dispatchDate) {
        return new ShipmentItem(ref, manifestNo, carrier, LocalDate.parse(dispatchDate),
                Instant.parse("2026-11-30T10:00:00Z"), ShipmentState.REGISTERED, 2, new BigDecimal("16.99"),
                "manifests/" + carrier + "/" + ref + ".json");
    }

    @Test
    void putThenGetReturnsTheSameItem() {
        ShipmentItem item = item("ref-1", "M-1", "C-1", "2026-11-30");
        repository.put(item);

        assertThat(repository.get("ref-1")).contains(item);
    }

    @Test
    void getUnknownReferenceIsEmpty() {
        assertThat(repository.get("nope")).isEmpty();
    }

    @Test
    void manifestExistsOnlyForRegisteredManifestNumbers() {
        repository.put(item("ref-1", "M-1", "C-1", "2026-11-30"));

        assertThat(repository.manifestExists("M-1")).isTrue();
        assertThat(repository.manifestExists("M-2")).isFalse();
    }

    @Test
    void listByCarrierIsOldestDispatchDateFirstAndOnlyThatCarrier() {
        repository.put(item("late", "M-1", "C-1", "2026-12-05"));
        repository.put(item("early", "M-2", "C-1", "2026-11-01"));
        repository.put(item("middle", "M-3", "C-1", "2026-11-20"));
        repository.put(item("other", "M-4", "C-2", "2026-11-10"));

        assertThat(repository.listByCarrier("C-1"))
                .extracting(ShipmentItem::shipmentRef)
                .containsExactly("early", "middle", "late");
    }

    @Test
    void listByCarrierWithoutShipmentsIsEmpty() {
        assertThat(repository.listByCarrier("C-9")).isEmpty();
    }

    @Test
    void removeDeletesTheItemAndTheManifestNumberIsFreeAgain() {
        repository.put(item("ref-1", "M-1", "C-1", "2026-11-30"));

        repository.remove("ref-1");

        assertThat(repository.get("ref-1")).isEmpty();
        assertThat(repository.manifestExists("M-1")).isFalse();
    }
}
