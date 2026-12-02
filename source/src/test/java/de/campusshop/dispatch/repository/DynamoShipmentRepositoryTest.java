package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.paginators.QueryIterable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Tests DynamoShipmentRepository by capturing the requests it sends to a mocked DynamoDbClient. This
 * checks the table, index names, sort direction and attribute names directly, which the in-memory
 * repository used by the API tests cannot do.
 */
@ExtendWith(MockitoExtension.class)
class DynamoShipmentRepositoryTest {

    private static final String TABLE = "campusshop-shipments";

    @Mock
    private DynamoDbClient dynamo;

    private DynamoShipmentRepository repository;

    @BeforeEach
    void setUp() {
        DispatchProperties properties = new DispatchProperties(
                new DispatchProperties.Archive("campusshop-dispatch-manifests"),
                new DispatchProperties.Shipments(TABLE),
                new DispatchProperties.Aws("http://localhost:4566", "eu-central-1", "test", "test"));
        repository = new DynamoShipmentRepository(dynamo, properties);
    }

    private static ShipmentItem item(String ref, String date) {
        return new ShipmentItem(ref, "manifest-" + ref, "carrier-1", LocalDate.parse(date),
                Instant.parse("2026-11-24T16:45:15.683850801Z"), ShipmentState.REGISTERED, 2,
                new BigDecimal("16.99"), "manifests/carrier-1/" + ref + ".json");
    }

    private Map<String, AttributeValue> capturedPutItem(ShipmentItem item) {
        repository.put(item);
        ArgumentCaptor<PutItemRequest> captor = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamo).putItem(captor.capture());
        assertThat(captor.getValue().tableName()).isEqualTo(TABLE);
        return captor.getValue().item();
    }

    @Test
    void putWritesAllNineAttributesWithTheRightTypes() {
        Map<String, AttributeValue> written = capturedPutItem(item("ref-1", "2026-11-20"));

        assertThat(written).containsOnlyKeys("shipmentRef", "manifestNo", "carrierId", "dispatchDate",
                "registeredAt", "state", "parcelCount", "totalCharge", "manifestKey");
        assertThat(written.get("shipmentRef").s()).isEqualTo("ref-1");
        assertThat(written.get("dispatchDate").s()).isEqualTo("2026-11-20");
        assertThat(written.get("state").s()).isEqualTo("REGISTERED");
        assertThat(written.get("parcelCount").n()).isEqualTo("2");
        assertThat(written.get("totalCharge").n()).isEqualTo("16.99");
    }

    @Test
    void itemWrittenByPutIsReadBackUnchangedByGet() {
        ShipmentItem original = item("ref-1", "2026-11-20");
        Map<String, AttributeValue> written = capturedPutItem(original);
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().item(written).build());

        assertThat(repository.get("ref-1")).contains(original);
    }

    @Test
    void getUsesTheShipmentRefAsKey() {
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().build());

        repository.get("ref-9");

        ArgumentCaptor<GetItemRequest> captor = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(dynamo).getItem(captor.capture());
        assertThat(captor.getValue().tableName()).isEqualTo(TABLE);
        assertThat(captor.getValue().key()).containsOnlyKeys("shipmentRef");
        assertThat(captor.getValue().key().get("shipmentRef").s()).isEqualTo("ref-9");
    }

    @Test
    void getReturnsEmptyWhenNoItemExists() {
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().build());

        assertThat(repository.get("missing")).isEmpty();
    }

    @Test
    void manifestExistsQueriesTheManifestIndex() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().count(1).build());

        assertThat(repository.manifestExists("manifest-1")).isTrue();

        ArgumentCaptor<QueryRequest> captor = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).query(captor.capture());
        QueryRequest request = captor.getValue();
        assertThat(request.tableName()).isEqualTo(TABLE);
        assertThat(request.indexName()).isEqualTo("manifest-index");
        assertThat(request.keyConditionExpression()).contains("manifestNo");
        assertThat(request.expressionAttributeValues().values())
                .extracting(AttributeValue::s).containsExactly("manifest-1");
        verify(dynamo, never()).scan(any(ScanRequest.class));
    }

    @Test
    void manifestExistsIsFalseWhenTheQueryFindsNothing() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().count(0).build());

        assertThat(repository.manifestExists("manifest-1")).isFalse();
    }

    @Test
    void listByCarrierQueriesTheCarrierIndexInAscendingOrder() {
        Map<String, AttributeValue> first = capturedPutItem(item("ref-1", "2026-11-20"));
        when(dynamo.queryPaginator(any(QueryRequest.class)))
                .thenAnswer(invocation -> new QueryIterable(dynamo, invocation.getArgument(0)));
        when(dynamo.query(any(QueryRequest.class)))
                .thenReturn(QueryResponse.builder().items(List.of(first)).count(1).build());

        List<ShipmentItem> result = repository.listByCarrier("carrier-1");

        ArgumentCaptor<QueryRequest> captor = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).queryPaginator(captor.capture());
        QueryRequest request = captor.getValue();
        assertThat(request.tableName()).isEqualTo(TABLE);
        assertThat(request.indexName()).isEqualTo("carrier-dispatch-index");
        assertThat(request.scanIndexForward()).isTrue();
        assertThat(request.keyConditionExpression()).contains("carrierId");
        assertThat(result).extracting(ShipmentItem::shipmentRef).containsExactly("ref-1");
        verify(dynamo, never()).scan(any(ScanRequest.class));
    }

    @Test
    void removeDeletesByShipmentRef() {
        repository.remove("ref-1");

        ArgumentCaptor<DeleteItemRequest> captor = ArgumentCaptor.forClass(DeleteItemRequest.class);
        verify(dynamo).deleteItem(captor.capture());
        assertThat(captor.getValue().tableName()).isEqualTo(TABLE);
        assertThat(captor.getValue().key().get("shipmentRef").s()).isEqualTo("ref-1");
    }
}
