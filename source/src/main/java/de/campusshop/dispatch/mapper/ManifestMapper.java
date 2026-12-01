package de.campusshop.dispatch.mapper;

import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.model.*;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

/**
 * Converts between the external tariff JSON, the internal model and the response DTOs.
 *
 * <p>TODO (student): implement the four methods — see CW2 spec §2.2 for the response shapes.
 */
@Component
public class ManifestMapper {

    /** External tariff JSON to the internal {@link Tariff}. */
    public Tariff toTariff(TariffResponse response) {
        Tariff tariff = new Tariff(response.tariffCode(), response.serviceName(), response.baseFee(), response.pricePerKg(), response.fuelSurchargeRate());
        return tariff;


    }


    /** One priced parcel. For an UNRATED parcel all tariff fields and the charge are null. */
    public ParcelCharge toParcelCharge(RatedParcel parcel) {
        String serviceName = null;
        BigDecimal baseFee = null;
        BigDecimal priceperKg = null;
        BigDecimal fuelSurchargeRate = null;
        BigDecimal charge = null;
        if (parcel.tariff() != null){
            serviceName = parcel.tariff().serviceName();
            baseFee = parcel.tariff().baseFee();
            priceperKg = parcel.tariff().pricePerKg();
            fuelSurchargeRate = parcel.tariff().fuelSurchargeRate();
            charge = parcel.charge();


        }
        ParcelCharge parcelCharge = new ParcelCharge(parcel.parcelNo(), parcel.tariffCode(), serviceName, parcel.weightKg(), baseFee, priceperKg, fuelSurchargeRate, parcel.charge(), parcel.rating());
        return parcelCharge;

    }



    /** The full registration response: the stored item plus every priced parcel. */
    public ShipmentRecord toRecord(ShipmentItem item, List<RatedParcel> parcels) {
        List <ParcelCharge> parcelsList = parcels.stream().map(this::toParcelCharge).toList();
        ShipmentRecord record = new ShipmentRecord(item.shipmentRef(), item.manifestNo(), item.carrierId(), item.dispatchDate(), item.registeredAt(), item.state(), item.parcelCount(), item.totalCharge(), item.manifestKey(), parcelsList);
        return record;


    }

    /** The stored item as returned by the read endpoints (no parcels). */
    public ShipmentSummary toSummary(ShipmentItem item) {
        return new ShipmentSummary(item.shipmentRef(), item.manifestNo(), item.carrierId(), item.dispatchDate(), item.registeredAt(), item.state(), item.parcelCount(), item.totalCharge(), item.manifestKey());




    }
}
