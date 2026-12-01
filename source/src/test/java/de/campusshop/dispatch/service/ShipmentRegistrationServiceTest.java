package de.campusshop.dispatch.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import de.campusshop.dispatch.client.TariffClient;
import de.campusshop.dispatch.dto.CarrierDto;
import de.campusshop.dispatch.dto.DispatchManifest;
import de.campusshop.dispatch.dto.ParcelDto;
import de.campusshop.dispatch.dto.ShipmentRecord;
import de.campusshop.dispatch.exception.DuplicateManifestException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.Rating;
import de.campusshop.dispatch.model.Tariff;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.AssertionsForClassTypes.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * Unit tests for {@link ShipmentRegistrationService} with <b>mocked</b> repository, archive and
 * tariff client. Cover the success path, the UNRATED path, the duplicate path and the clean-up when
 * the DynamoDB write fails. The mocks are wired for you below.
 */
@ExtendWith(MockitoExtension.class)
class ShipmentRegistrationServiceTest {

    @Mock
    private ShipmentRepository shipments;
    @Mock
    private ManifestArchive archive;
    @Mock
    private TariffClient tariffClient;

    private ShipmentRegistrationService service;

    private final Clock clock = Clock.fixed(Instant.parse("2026-11-20T09:15:00Z"), ZoneOffset.UTC);

    @BeforeEach
    void setUp() {
        service = new ShipmentRegistrationService(shipments, archive, tariffClient, new ChargeCalculator(),
                new ManifestMapper(), clock);
    }

    @Test

    void registersArchivesAndIndexesAShipment() throws JsonProcessingException {
        // TODO: stub tariffClient.findTariff(...), call register(...), assert the charges, the total and
        //       that archive.archive(...) and shipments.put(...) were called
        String json = """
                {"manifestNo":"4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8",
                 "carrier":{"carrierId":"9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b","name":"DHL","contactEmail":"test@gmail.com"},
                 "dispatchDate":"2026-11-20","originWarehouse":"EDI-01",
                 "parcels":[{"tariffCode":"TRF-1","weightKg":2.5},{"tariffCode":"TRF-2","weightKg":0.8}]}
                """;

        DispatchManifest manifest = new DispatchManifest("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8", new CarrierDto("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "DHL", "test@gmail.com"), LocalDate.parse("2026-11-20"), "EDI-01", List.of(new ParcelDto("TRF-1", new BigDecimal("2.5")), new ParcelDto("TRF-2", new BigDecimal("0.8"))));
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(new Tariff("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"))));
        when(tariffClient.findTariff("TRF-2")).thenReturn(Optional.of(new Tariff("TRF-2", "Express", new BigDecimal("6.00"), new BigDecimal("2.00"), new BigDecimal("0.15"))));

        ShipmentRecord record = service.register(manifest, json.getBytes());

        assertThat(record.parcels().get(0).charge()).isEqualByComparingTo("8.25");
        assertThat(record.parcels().get(1).charge()).isEqualByComparingTo("8.74");
        assertThat(record.totalCharge()).isEqualByComparingTo("16.99");
        assertThat(record.parcelCount()).isEqualTo(2);

        verify(archive).archive(any(), any());
        verify(shipments).put(any());

    }

    @Test

    void unknownTariffLeavesTheParcelUnrated() {
        DispatchManifest manifest = new DispatchManifest("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8", new CarrierDto("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "DHL", "test@gmail.com"), LocalDate.parse("2026-11-20"), "EDI-01", List.of(new ParcelDto("TRF-1", new BigDecimal("2.5")), new ParcelDto("TRF-2", new BigDecimal("0.8"))));
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(new Tariff("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"))));
        when(tariffClient.findTariff("TRF-2")).thenReturn(Optional.empty());

        ShipmentRecord record = service.register(manifest, "{}".getBytes());

        assertThat(record.parcels().get(1).rating()).isEqualTo(Rating.UNRATED);
        assertThat(record.parcels().get(1).charge()).isNull();
        assertThat(record.parcelCount()).isEqualTo(2);
        assertThat(record.totalCharge()).isEqualByComparingTo("8.25");
    }

    @Test

    void duplicateManifestIsRejectedBeforeAnythingIsWritten() {
        DispatchManifest manifest = new DispatchManifest("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8", new CarrierDto("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "DHL", "test@gmail.com"), LocalDate.parse("2026-11-20"), "EDI-01", List.of(new ParcelDto("TRF-1", new BigDecimal("2.5")), new ParcelDto("TRF-2", new BigDecimal("0.8"))));
        when(shipments.manifestExists("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8")).thenReturn(true);

        assertThrows(DuplicateManifestException.class, () -> service.register(manifest, "{}".getBytes()));

        verify(archive, never()).archive(any(), any());
        verify(shipments, never()).put(any());
    }

    @Test

    void failedIndexWriteRemovesTheArchivedManifest() {
        DispatchManifest manifest = new DispatchManifest("4b1d2c3e-5f60-4a71-8b92-a3b4c5d6e7f8", new CarrierDto("9c8b7a65-4d3e-4f21-9a0b-1c2d3e4f5a6b", "DHL", "test@gmail.com"), LocalDate.parse("2026-11-20"), "EDI-01", List.of(new ParcelDto("TRF-1", new BigDecimal("2.5")), new ParcelDto("TRF-2", new BigDecimal("0.8"))));
        when(tariffClient.findTariff("TRF-1")).thenReturn(Optional.of(new Tariff("TRF-1", "Standard", new BigDecimal("4.50"), new BigDecimal("1.20"), new BigDecimal("0.10"))));
        when(tariffClient.findTariff("TRF-2")).thenReturn(Optional.of(new Tariff("TRF-2", "Express", new BigDecimal("6.00"), new BigDecimal("2.00"), new BigDecimal("0.15"))));
        doThrow(new RuntimeException("DynamoDB down")).when(shipments).put(any());

        assertThrows(RuntimeException.class, () -> service.register(manifest, "{}".getBytes()));

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(archive).archive(key.capture(), any());
        verify(archive).remove(key.getValue());
    }
}
