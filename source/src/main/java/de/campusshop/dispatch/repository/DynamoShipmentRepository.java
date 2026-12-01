package de.campusshop.dispatch.repository;

import de.campusshop.dispatch.config.DispatchProperties;
import de.campusshop.dispatch.model.ShipmentItem;
import de.campusshop.dispatch.model.ShipmentState;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Repository;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;

import javax.swing.text.html.Option;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * DynamoDB implementation of {@link ShipmentRepository}. The table and both GSIs are pre-created by
 * the environment; never create them here. Use {@code GetItem} and {@code Query} only — no
 * {@code Scan}.
 *
 * <ul>
 *   <li>partition key {@code shipmentRef};</li>
 *   <li>{@code manifest-index}: partition key {@code manifestNo} (duplicate check);</li>
 *   <li>{@code carrier-dispatch-index}: partition key {@code carrierId}, sort key {@code dispatchDate}.</li>
 * </ul>
 *
 * <p>TODO (student): implement the five methods — see CW2 spec §4.2 and Appendix D.
 */
@Repository
@Profile("!inmemory")
public class DynamoShipmentRepository implements ShipmentRepository {

    static final String MANIFEST_INDEX = "manifest-index";
    static final String CARRIER_DISPATCH_INDEX = "carrier-dispatch-index";

    private final DynamoDbClient dynamo;
    private final String table;

    public DynamoShipmentRepository(DynamoDbClient dynamo, DispatchProperties properties) {
        this.dynamo = dynamo;
        this.table = properties.shipments().table();
    }

    @Override
    public void put(ShipmentItem item) {

        dynamo.putItem(PutItemRequest.builder().tableName(table).item(Map.of("shipmentRef", AttributeValue.builder().s(item.shipmentRef()).build(), "manifestNo", AttributeValue.builder().s(item.manifestNo()).build(), "carrierId", AttributeValue.builder().s(item.carrierId()).build(), "dispatchDate", AttributeValue.builder().s(item.dispatchDate().toString()).build(), "registeredAt", AttributeValue.builder().s(item.registeredAt().toString()).build(), "state", AttributeValue.builder().s(item.state().name()).build(), "parcelCount", AttributeValue.builder().n(String.valueOf(item.parcelCount())).build(), "totalCharge", AttributeValue.builder().n(item.totalCharge().toPlainString()).build(), "manifestKey", AttributeValue.builder().s(item.manifestKey()).build())).build());
    }

    @Override
    public Optional<ShipmentItem> get(String shipmentRef) {

       Map<String, AttributeValue>  keyMap = Map.of("shipmentRef", AttributeValue.builder().s(shipmentRef).build());

       GetItemResponse response = dynamo.getItem(GetItemRequest.builder().tableName(table).key(keyMap).build());
       if (response.hasItem()){
           Map<String, AttributeValue> i = response.item();

           ShipmentItem shipment = new ShipmentItem(i.get("shipmentRef").s(),
                   i.get("manifestNo").s(), i.get("carrierId").s(), LocalDate.parse(i.get("dispatchDate").s()), Instant.parse(i.get("registeredAt").s()), ShipmentState.valueOf(i.get("state").s()),
                   Integer.parseInt(i.get("parcelCount").n()), new BigDecimal(i.get("totalCharge").n()),
                   i.get("manifestKey").s()
           );
           return Optional.of(shipment);

       }else{
           return Optional.empty();
       }
    }

    @Override
    public boolean manifestExists(String manifestNo) {
        return dynamo.query(QueryRequest.builder()
                .tableName(table).indexName("manifest-index").keyConditionExpression("manifestNo = :m").expressionAttributeValues(Map.of(":m", AttributeValue.builder().s(manifestNo).build())).build()).count() > 0;
    }

    @Override
    public List<ShipmentItem> listByCarrier(String carrierId) {
        return dynamo.queryPaginator(QueryRequest.builder().tableName(table).indexName("carrier-dispatch-index").keyConditionExpression("carrierId = :c").expressionAttributeValues(Map.of(":c", AttributeValue.builder().s(carrierId).build()))
                        .scanIndexForward(true).build()).items().stream().map(i -> new ShipmentItem(
                        i.get("shipmentRef").s(), i.get("manifestNo").s(), i.get("carrierId").s(),
                        LocalDate.parse(i.get("dispatchDate").s()), Instant.parse(i.get("registeredAt").s()), ShipmentState.valueOf(i.get("state").s()), Integer.parseInt(i.get("parcelCount").n()),
                        new BigDecimal(i.get("totalCharge").n()), i.get("manifestKey").s())).toList();



    }

    @Override
    public void remove(String shipmentRef) {
        dynamo.deleteItem(DeleteItemRequest.builder().tableName(table).key(Map.of("shipmentRef", AttributeValue.builder().s(shipmentRef).build())).build());
    }
}
