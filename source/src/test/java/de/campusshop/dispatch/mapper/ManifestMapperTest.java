package de.campusshop.dispatch.mapper;

import de.campusshop.dispatch.dto.ParcelCharge;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.dto.TariffResponse;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.RatedParcel;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.model.Tariff;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Unit tests for ManifestMapper, covering the RATED and UNRATED mapping rules. */
class ManifestMapperTest {

    private final ManifestMapper mapper = new ManifestMapper();

    private static final Tariff STANDARD = new Tariff("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"));

    private static ShipmentItem item() {
        return new ShipmentItem("ref-1", "manifest-1", "carrier-1", LocalDate.parse("2026-11-20"), Instant.parse("2026-11-20T09:15:00Z"), ShipmentState.REGISTERED, 2, new BigDecimal("8.25"),
                "manifests/carrier-1/ref-1.json");
    }

    @Test
    void toTariffCopiesEveryPricingField() {
        TariffResponse response = new TariffResponse("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"), 2);

        Tariff tariff = mapper.toTariff(response);

        assertThat(tariff).isEqualTo(STANDARD);
    }

    @Test
    void ratedParcelKeepsTariffFieldsAndCharge() {
        ParcelCharge charge = mapper.toParcelCharge(new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), STANDARD, new BigDecimal("8.25")));

        assertThat(charge.rating()).isEqualTo(Rating.RATED);
        assertThat(charge.serviceName()).isEqualTo("Standard");
        assertThat(charge.baseFee()).isEqualByComparingTo("4.50");
        assertThat(charge.pricePerKg()).isEqualByComparingTo("1.20");
        assertThat(charge.fuelSurchargeRate()).isEqualByComparingTo("0.10");
        assertThat(charge.charge()).isEqualByComparingTo("8.25");
    }

    @Test
    void unratedParcelHasNullTariffFieldsButKeepsParcelNoAndWeight() {
        ParcelCharge charge = mapper.toParcelCharge(
                new RatedParcel(2, "TRF-350", new BigDecimal("1.0"), null, null));

        assertThat(charge.rating()).isEqualTo(Rating.UNRATED);
        assertThat(charge.parcelNo()).isEqualTo(2);
        assertThat(charge.tariffCode()).isEqualTo("TRF-350");
        assertThat(charge.weightKg()).isEqualByComparingTo("1.0");
        assertThat(charge.serviceName()).isNull();
        assertThat(charge.baseFee()).isNull();
        assertThat(charge.pricePerKg()).isNull();
        assertThat(charge.fuelSurchargeRate()).isNull();
        assertThat(charge.charge()).isNull();
    }

    @Test
    void toRecordKeepsParcelsInManifestOrder() {
        List<RatedParcel> parcels = List.of(
                new RatedParcel(1, "TRF-1", new BigDecimal("2.5"), STANDARD, new BigDecimal("8.25")), new RatedParcel(2, "TRF-350", new BigDecimal("1.0"), null, null));

        ShipmentRecord record = mapper.toRecord(item(), parcels);

        assertThat(record.parcels()).extracting(ParcelCharge::parcelNo).containsExactly(1, 2);
        assertThat(record.parcels()).extracting(ParcelCharge::rating).containsExactly(Rating.RATED, Rating.UNRATED);
        assertThat(record.totalCharge()).isEqualByComparingTo("8.25");
        assertThat(record.parcelCount()).isEqualTo(2);
    }

    @Test
    void toSummaryCopiesEveryItemField() {
        ShipmentItem item = item();

        ShipmentSummary summary = mapper.toSummary(item);

        assertThat(summary.shipmentRef()).isEqualTo(item.shipmentRef());
        assertThat(summary.manifestNo()).isEqualTo(item.manifestNo());
        assertThat(summary.carrierId()).isEqualTo(item.carrierId());
        assertThat(summary.dispatchDate()).isEqualTo(item.dispatchDate());
        assertThat(summary.registeredAt()).isEqualTo(item.registeredAt());
        assertThat(summary.state()).isEqualTo(item.state());
        assertThat(summary.parcelCount()).isEqualTo(item.parcelCount());
        assertThat(summary.totalCharge()).isEqualByComparingTo(item.totalCharge());
        assertThat(summary.manifestKey()).isEqualTo(item.manifestKey());
    }
}
