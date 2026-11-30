package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.RatedParcel;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ManifestKeys;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.ArrayList;
import java.util.List;

/**
 * Registers a validated manifest. Dependencies are wired for you through constructor injection.
 *
 * archive in S3, price every parcel, index in DynamoDB, and remove the archived object again if the
 * DynamoDB write fails.
 */
@Service
public class ShipmentRegistrationService {

    private static final Logger log = LoggerFactory.getLogger(ShipmentRegistrationService.class);

    private final ShipmentRepository shipments;
    private final ManifestArchive archive;
    private final TariffClient tariffClient;
    private final ChargeCalculator calculator;
    private final ManifestMapper mapper;
    private final Clock clock;

    public ShipmentRegistrationService(ShipmentRepository shipments, ManifestArchive archive, TariffClient tariffClient,
                                       ChargeCalculator calculator, ManifestMapper mapper, Clock clock) {
        this.shipments = shipments;
        this.archive = archive;
        this.tariffClient = tariffClient;
        this.calculator = calculator;
        this.mapper = mapper;
        this.clock = clock;
    }

    /**
     * @param manifest    the parsed and validated manifest
     * @param rawManifest the request body exactly as received; this is what goes to S3
     */
    public ShipmentRecord register(DispatchManifest manifest, byte[] rawManifest) {
        if (shipments.manifestExists(manifest.manifestNo())){
            throw new DuplicateManifestException(manifest.manifestNo());
        }

        String shipmentRef = UUID.randomUUID().toString();

        String manifestKey = ManifestKeys.keyFor(
                manifest.carrier().carrierId(),
                shipmentRef
        );
        archive.archive(manifestKey, rawManifest);

        List<RatedParcel> ratedParcels = new ArrayList<>();
        BigDecimal totalCharge = BigDecimal.ZERO;
        int parcelNo = 1;

        for (var parcel: manifest.parcels()){
            Optional<Tariff> tariffResult =
                    tariffClient.findTariff(parcel.tariffCode());

            if(tariffResult.isPresent()){
                Tariff tariff = tariffResult.get();

                BigDecimal charge = calculator.charge(
                        tariff,
                        parcel.weightKg()
                );

                ratedParcels.add(new RatedParcel(
                        parcelNo,
                        parcel.tariffCode(),
                        parcel.weightKg(),
                        tariff,
                        charge
                ));
                totalCharge = totalCharge.add(charge);

            }else{
                log.warn(
                        "Parcel is UNRATED: shipmentRef={}, manifestNo={}, parcelNo={}, tariffCode={}",
                        shipmentRef,
                        manifest.manifestNo(),
                        parcelNo,
                        parcel.tariffCode()
                );

                ratedParcels.add(new RatedParcel(
                        parcelNo,
                        parcel.tariffCode(),
                        parcel.weightKg(),
                        null,
                        null
                ));

            }
            parcelNo++;
        }
        Instant registeredAt = Instant.now(clock);

        ShipmentItem item = new ShipmentItem(
                shipmentRef,
                manifest.manifestNo(),
                manifest.carrier().carrierId(),
                manifest.dispatchDate(),
                registeredAt,
                ShipmentState.REGISTERED,
                manifest.parcels().size(),
                totalCharge,
                manifestKey
        );

        try{
            shipments.put(item);

            log.info(
                    "Shipment registered successfully: shipmentRef={}, manifestNo={}, carrierId={}, parcelCount={}, totalCharge={}",
                    shipmentRef,
                    manifest.manifestNo(),
                    manifest.carrier().carrierId(),
                    manifest.parcels().size(),
                    totalCharge
            );

        } catch (RuntimeException exception) {

            log.error(
                    "DynamoDB write failed for shipmentRef={}, manifestNo={}. Attempting S3 cleanup.",
                    shipmentRef,
                    manifest.manifestNo(),
                    exception
            );

            try {
                archive.remove(manifestKey);

                log.info(
                        "S3 cleanup successful after failed DynamoDB write: shipmentRef={}, manifestNo={}, manifestKey={}",
                        shipmentRef,
                        manifest.manifestNo(),
                        manifestKey
                );

            } catch (RuntimeException cleanupException) {

                log.error(
                        "S3 cleanup failed after DynamoDB write failure: shipmentRef={}, manifestNo={}, manifestKey={}",
                        shipmentRef,
                        manifest.manifestNo(),
                        manifestKey,
                        cleanupException
                );

                exception.addSuppressed(cleanupException);
            }

            throw exception;
        }


        return mapper.toRecord(item, ratedParcels);
    }
}
