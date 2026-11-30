package de.campusshop.dispatch.service;

import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.ManifestValidationException;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Optional;

/**
 * Read and delete operations on registered shipments. Unknown shipments end in
 * {@code ShipmentNotFoundException} (404).
 *
 * <p>Deletion Policy: Deleting a shipment removes the DynamoDB index entry and the archived manifest in S3.
 * What is returned is a 204 No Content on a successful deletion, and 404 if the shipmentRef does not exist.
 * The DynamoDB entry is removed before the S3 object as if a S3 deletion was to fail and leave an orphaned manifest, it avoids leaving an accessible shipment whose
 * archive manifest has been deleted.
 * I decided to implement the method this way as once a shipment is deleted there is no need to retain its manifest, so the whole record is removed.
 * CW2 spec §2.1.
 */
@Service
public class ShipmentQueryService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentQueryService.class);

    private final ShipmentRepository shipments;
    private final ManifestArchive archive;
    private final ManifestMapper mapper;

    public ShipmentQueryService(ShipmentRepository shipments, ManifestArchive archive, ManifestMapper mapper) {
        this.shipments = shipments;
        this.archive = archive;
        this.mapper = mapper;
    }

    public ShipmentSummary find(String shipmentRef) {
        return mapper.toSummary(shipments.get(shipmentRef).orElseThrow(()-> new ShipmentNotFoundException(shipmentRef)));
    }

    /** Oldest dispatchDate first. */
    public List<ShipmentSummary> listByCarrier(String carrierId) {
        return shipments.listByCarrier(carrierId).stream().map(mapper::toSummary).toList();
    }

    /** The archived manifest bytes. */
    public byte[] manifest(String shipmentRef) {
        ShipmentItem item = shipments.get(shipmentRef).orElseThrow(()-> new ShipmentNotFoundException(shipmentRef));
        return archive.fetch(item.manifestKey()).orElseThrow(()-> new ShipmentNotFoundException(shipmentRef));

    }

    public void delete(String shipmentRef) {
        ShipmentItem item = shipments.get(shipmentRef).orElseThrow(() -> new ShipmentNotFoundException(shipmentRef));
        shipments.remove(shipmentRef);
        archive.remove(item.manifestKey());
        log.info("Deleted shipment {} and its manifest{}",shipmentRef, item.manifestKey());
    }
}
