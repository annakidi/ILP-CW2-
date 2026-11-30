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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Repository test with a mocked DynamoDbClient: checks the exact requests we send and how we map replies. */
@ExtendWith(MockitoExtension.class)
class DynamoShipmentRepositoryTest {

    private static final String TABLE = "shipments-table";

    @Mock
    private DynamoDbClient dynamo;

    private DynamoShipmentRepository repository;

    private static final ShipmentItem ITEM = new ShipmentItem("ref-1", "M-1", "C-1", LocalDate.of(2026, 11, 30),
            Instant.parse("2026-11-30T10:00:00Z"), ShipmentState.REGISTERED, 2, new BigDecimal("16.99"),
            "manifests/C-1/ref-1.json");

    @BeforeEach
    void setUp() {
        DispatchProperties properties = new DispatchProperties(
                new DispatchProperties.Archive("bucket"),
                new DispatchProperties.Shipments(TABLE),
                new DispatchProperties.Aws("http://localhost:4566", "eu-central-1", "test", "test"));
        repository = new DynamoShipmentRepository(dynamo, properties);
    }

    private static AttributeValue s(String value) {
        return AttributeValue.builder().s(value).build();
    }

    private static AttributeValue n(String value) {
        return AttributeValue.builder().n(value).build();
    }

    /** The item exactly as it should be stored: attribute names matter because the GSIs are built on them. */
    private static Map<String, AttributeValue> stored(ShipmentItem item) {
        return Map.of(
                "shipmentRef", s(item.shipmentRef()),
                "manifestNo", s(item.manifestNo()),
                "carrierId", s(item.carrierId()),
                "dispatchDate", s(item.dispatchDate().toString()),
                "registeredAt", s(item.registeredAt().toString()),
                "state", s(item.state().name()),
                "parcelCount", n(Integer.toString(item.parcelCount())),
                "totalCharge", n(item.totalCharge().toPlainString()),
                "manifestKey", s(item.manifestKey()));
    }

    @Test
    void putWritesEveryAttributeToTheConfiguredTable() {
        repository.put(ITEM);

        ArgumentCaptor<PutItemRequest> captor = ArgumentCaptor.forClass(PutItemRequest.class);
        verify(dynamo).putItem(captor.capture());
        PutItemRequest request = captor.getValue();

        assertThat(request.tableName()).isEqualTo(TABLE);
        assertThat(request.item()).isEqualTo(stored(ITEM));
    }

    @Test
    void getMapsTheStoredItemBackToAShipment() {
        when(dynamo.getItem(any(GetItemRequest.class)))
                .thenReturn(GetItemResponse.builder().item(stored(ITEM)).build());

        assertThat(repository.get("ref-1")).contains(ITEM);

        ArgumentCaptor<GetItemRequest> captor = ArgumentCaptor.forClass(GetItemRequest.class);
        verify(dynamo).getItem(captor.capture());
        assertThat(captor.getValue().tableName()).isEqualTo(TABLE);
        assertThat(captor.getValue().key()).isEqualTo(Map.of("shipmentRef", s("ref-1")));
    }

    @Test
    void getReturnsEmptyWhenDynamoHasNoItem() {
        when(dynamo.getItem(any(GetItemRequest.class))).thenReturn(GetItemResponse.builder().build());

        assertThat(repository.get("nope")).isEmpty();
    }

    @Test
    void manifestExistsQueriesTheManifestIndexForOneItem() {
        when(dynamo.query(any(QueryRequest.class)))
                .thenReturn(QueryResponse.builder().items(List.of(stored(ITEM))).build());

        assertThat(repository.manifestExists("M-1")).isTrue();

        ArgumentCaptor<QueryRequest> captor = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo).query(captor.capture());
        QueryRequest request = captor.getValue();
        assertThat(request.tableName()).isEqualTo(TABLE);
        assertThat(request.indexName()).isEqualTo(DynamoShipmentRepository.MANIFEST_INDEX);
        assertThat(request.keyConditionExpression()).isEqualTo("manifestNo = :m");
        assertThat(request.expressionAttributeValues()).isEqualTo(Map.of(":m", s("M-1")));
        assertThat(request.limit()).isEqualTo(1);
    }

    @Test
    void manifestExistsIsFalseWhenTheQueryFindsNothing() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().build());

        assertThat(repository.manifestExists("M-9")).isFalse();
    }

    @Test
    void listByCarrierFollowsPaginationAndQueriesOldestFirst() {
        ShipmentItem second = new ShipmentItem("ref-2", "M-2", "C-1", LocalDate.of(2026, 12, 1),
                Instant.parse("2026-11-30T10:00:00Z"), ShipmentState.REGISTERED, 1, new BigDecimal("8.25"),
                "manifests/C-1/ref-2.json");
        Map<String, AttributeValue> lastKey = Map.of("shipmentRef", s("ref-1"));

        when(dynamo.query(any(QueryRequest.class))).thenReturn(
                QueryResponse.builder().items(List.of(stored(ITEM))).lastEvaluatedKey(lastKey).build(),
                QueryResponse.builder().items(List.of(stored(second))).build());

        assertThat(repository.listByCarrier("C-1")).containsExactly(ITEM, second);

        ArgumentCaptor<QueryRequest> captor = ArgumentCaptor.forClass(QueryRequest.class);
        verify(dynamo, times(2)).query(captor.capture());
        QueryRequest first = captor.getAllValues().get(0);
        QueryRequest next = captor.getAllValues().get(1);

        assertThat(first.indexName()).isEqualTo(DynamoShipmentRepository.CARRIER_DISPATCH_INDEX);
        assertThat(first.keyConditionExpression()).isEqualTo("carrierId = :c");
        assertThat(first.expressionAttributeValues()).isEqualTo(Map.of(":c", s("C-1")));
        assertThat(first.scanIndexForward()).isTrue();
        assertThat(first.hasExclusiveStartKey()).isFalse();
        assertThat(next.exclusiveStartKey()).isEqualTo(lastKey);
    }

    @Test
    void listByCarrierWithoutResultsIsEmpty() {
        when(dynamo.query(any(QueryRequest.class))).thenReturn(QueryResponse.builder().build());

        assertThat(repository.listByCarrier("C-9")).isEmpty();
    }

    @Test
    void removeDeletesByPartitionKey() {
        repository.remove("ref-1");

        ArgumentCaptor<DeleteItemRequest> captor = ArgumentCaptor.forClass(DeleteItemRequest.class);
        verify(dynamo).deleteItem(captor.capture());
        assertThat(captor.getValue().tableName()).isEqualTo(TABLE);
        assertThat(captor.getValue().key()).isEqualTo(Map.of("shipmentRef", s("ref-1")));
    }
}
