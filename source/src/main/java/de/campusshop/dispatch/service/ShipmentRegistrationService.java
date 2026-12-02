package de.campusshop.dispatch.service;

import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.*;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import de.campusshop.dispatch.model.RatedParcel;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Registers a validated manifest. Dependencies are wired for you through constructor injection.
 *
 * <p>TODO (student): implement {@link #register} in the order of CW2 spec §4.0 — duplicate check,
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
        long startNanos = System.nanoTime();
        long tariffNanos = 0;
        if (shipments.manifestExists(manifest.manifestNo())){
            throw new DuplicateManifestException(manifest.manifestNo());
        }
        String shipmentRef = UUID.randomUUID().toString();
        //manifests/{carrierId}/{shipmentRef}.json
        String manifestKey = "manifests/" + manifest.carrier().carrierId() + "/" + shipmentRef+ ".json";
        archive.archive(manifestKey, rawManifest);
        List<RatedParcel> ratedParcels = new ArrayList<>();
        BigDecimal totalCharge = BigDecimal.ZERO;

        for (int i = 0; i < manifest.parcels().size(); i++) {
            // the parcel at position i
            int parcelNo = i+1;
            // its parcelNo is i + 1
            long tariffStart = System.nanoTime();
            Optional<Tariff> tariff = tariffClient.findTariff(manifest.parcels().get(i).tariffCode());
            tariffNanos += System.nanoTime() - tariffStart;




            if (!(tariff.isEmpty())) {
                Tariff tariffFound = tariff.get();
                BigDecimal charge = calculator.charge(tariffFound, manifest.parcels().get(i).weightKg());
                RatedParcel parcel = new RatedParcel(parcelNo, manifest.parcels().get(i).tariffCode(), manifest.parcels().get(i).weightKg(), tariffFound, charge);
                ratedParcels.add(parcel);
                totalCharge = totalCharge.add(charge);

            } else {
                log.warn("Parcel {} of shipment {} is UNRATED (tariff code {})", parcelNo, shipmentRef, manifest.parcels().get(i).tariffCode());
                RatedParcel parcel = new RatedParcel(parcelNo, manifest.parcels().get(i).tariffCode(), manifest.parcels().get(i).weightKg(), null, null);
                ratedParcels.add(parcel);

            }

        }
        int size = ratedParcels.size();
        ShipmentItem item = new ShipmentItem(shipmentRef, manifest.manifestNo(), manifest.carrier().carrierId(), manifest.dispatchDate(), Instant.now(clock), ShipmentState.REGISTERED, size, totalCharge, manifestKey);
        try {
            shipments.put(item);
        } catch (RuntimeException e) {
            archive.remove(manifestKey);
            throw e;
        }

        log.info("Registered shipment {} for manifest {} ({} parcels, total {}) in {} ms, of which tariff lookups {} ms",
                shipmentRef, manifest.manifestNo(), size, totalCharge,
                (System.nanoTime() - startNanos) / 1_000_000, tariffNanos / 1_000_000);
        return mapper.toRecord(item, ratedParcels);



    }
}
