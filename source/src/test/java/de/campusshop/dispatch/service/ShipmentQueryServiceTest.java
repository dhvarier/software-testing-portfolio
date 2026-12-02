package de.campusshop.dispatch.service;

import de.campusshop.dispatch.dto.ShipmentSummary;
import de.campusshop.dispatch.exception.ShipmentNotFoundException;
import de.campusshop.dispatch.mapper.ManifestMapper;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import de.campusshop.dispatch.repository.ManifestArchive;
import de.campusshop.dispatch.repository.ShipmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Unit tests for ShipmentQueryService with a mocked repository and archive. */
@ExtendWith(MockitoExtension.class)
class ShipmentQueryServiceTest {

    @Mock
    private ShipmentRepository shipments;
    @Mock
    private ManifestArchive archive;

    private ShipmentQueryService service;

    private static final ShipmentItem ITEM = new ShipmentItem("ref-1", "manifest-1", "carrier-1",
            LocalDate.parse("2026-11-20"), Instant.parse("2026-11-20T09:15:00Z"), ShipmentState.REGISTERED, 2,
            new BigDecimal("16.99"), "manifests/carrier-1/ref-1.json");

    @BeforeEach
    void setUp() {
        service = new ShipmentQueryService(shipments, archive, new ManifestMapper());
    }

    @Test
    void findReturnsTheSummary() {
        when(shipments.get("ref-1")).thenReturn(Optional.of(ITEM));

        assertThat(service.find("ref-1").shipmentRef()).isEqualTo("ref-1");
    }

    @Test
    void findOfUnknownRefThrowsNotFound() {
        when(shipments.get("missing")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.find("missing")).isInstanceOf(ShipmentNotFoundException.class);
    }

    @Test
    void listByCarrierKeepsTheRepositoryOrder() {
        ShipmentItem later = new ShipmentItem("ref-2", "manifest-2", "carrier-1", LocalDate.parse("2026-11-21"),
                ITEM.registeredAt(), ShipmentState.REGISTERED, 1, new BigDecimal("8.25"), "manifests/carrier-1/ref-2.json");
        when(shipments.listByCarrier("carrier-1")).thenReturn(List.of(ITEM, later));

        assertThat(service.listByCarrier("carrier-1")).extracting(ShipmentSummary::shipmentRef).containsExactly("ref-1", "ref-2");
    }

    @Test
    void manifestReturnsTheArchivedBytes() {
        byte[] bytes = "{\"manifestNo\":\"manifest-1\"}".getBytes();
        when(shipments.get("ref-1")).thenReturn(Optional.of(ITEM));
        when(archive.fetch(ITEM.manifestKey())).thenReturn(Optional.of(bytes));

        assertThat(service.manifest("ref-1")).isEqualTo(bytes);


    }

    @Test
    void manifestMissingFromTheArchiveThrowsNotFound() {
        when(shipments.get("ref-1")).thenReturn(Optional.of(ITEM));

        when(archive.fetch(ITEM.manifestKey())).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.manifest("ref-1")).isInstanceOf(ShipmentNotFoundException.class);
    }

    @Test
    void deleteRemovesBothTheItemAndTheArchivedManifest() {
        when(shipments.get("ref-1")).thenReturn(Optional.of(ITEM));

        service.delete("ref-1");

        verify(shipments).remove("ref-1");
        verify(archive).remove(ITEM.manifestKey());
    }

    @Test
    void deleteOfUnknownRefRemovesNothing() {
        when(shipments.get("missing")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.delete("missing")).isInstanceOf(ShipmentNotFoundException.class);
        verify(shipments, never()).remove(anyString());
        verify(archive, never()).remove(anyString());
    }
}
