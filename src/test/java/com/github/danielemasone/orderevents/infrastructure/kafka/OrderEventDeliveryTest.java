package com.github.danielemasone.orderevents.infrastructure.kafka;

import com.github.danielemasone.orderevents.PostgresTestSupport;
import com.github.danielemasone.orderevents.api.dto.CreateOrderRequest;
import com.github.danielemasone.orderevents.application.EventPublisher;
import com.github.danielemasone.orderevents.application.OrderService;
import com.github.danielemasone.orderevents.domain.OrderCreatedEvent;
import com.github.danielemasone.orderevents.infrastructure.persistence.OrderRepository;
import com.github.danielemasone.orderevents.infrastructure.persistence.ProcessedEventRepository;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.kafka.KafkaContainer;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

@SpringBootTest(properties = "spring.kafka.consumer.group-id=" + OrderEventDeliveryTest.GROUP)
@DirtiesContext
class OrderEventDeliveryTest extends PostgresTestSupport {

    static final String GROUP = "order-event-delivery-test";
    private static final TopicPartition ORDERS = new TopicPartition("order.created.v1", 0);
    private static final TopicPartition DEAD_LETTERS = new TopicPartition("order.created.v1.dlt", 0);
    private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(30);

    @Container
    static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.3.1");

    @Autowired
    private OrderService orderService;
    @Autowired
    private EventPublisher publisher;
    @Autowired
    private OrderRepository orders;
    @Autowired
    private ProcessedEventRepository processedEvents;
    @Autowired
    private KafkaProperties kafkaProperties;

    @DynamicPropertySource
    static void brokerProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Test
    void publishesProcessesDeduplicatesAndRecoversOrderEvents() {
        var amount = new BigDecimal("199.90");
        try (var observer = new KafkaConsumer<String, OrderCreatedEvent>(kafkaProperties.buildConsumerProperties());
             var admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()))) {
            var order = orderService.createOrder(new CreateOrderRequest("broker-test", amount));
            assertThat(orders.findById(order.id())).isPresent();

            var original = readFirstRecord(observer, ORDERS);
            var event = original.value();
            assertThat(original.key()).isEqualTo(event.eventId().toString());
            assertThat(original.headers()).isEmpty();
            assertThat(event.orderId()).isEqualTo(order.id());
            assertThat(event.eventType()).isEqualTo("OrderCreated");
            assertThat(event.customerId()).isEqualTo(order.customerId());
            assertThat(event.amount()).isEqualByComparingTo(amount);

            awaitCommittedOffset(admin, original.offset() + 1);
            var marker = processedEvents.findById(event.eventId()).orElseThrow();
            assertThat(marker.getEventType()).isEqualTo(event.eventType());

            publisher.publish(event);
            awaitCommittedOffset(admin, original.offset() + 2);
            assertThat(processedEvents.findById(event.eventId()).orElseThrow().getProcessedAt())
                    .isEqualTo(marker.getProcessedAt());

            // PostgreSQL rejects an event type longer than the migrated column permits.
            var rejected = new OrderCreatedEvent(UUID.randomUUID(), "x".repeat(101),
                    event.occurredAt(), event.orderId(), event.customerId(), event.amount());
            publisher.publish(rejected);
            var deadLetter = readFirstRecord(observer, DEAD_LETTERS);
            assertThat(deadLetter.key()).isEqualTo(rejected.eventId().toString());
            assertThat(deadLetter.value()).isEqualTo(rejected);
            awaitCommittedOffset(admin, original.offset() + 3);
            assertThat(processedEvents.existsById(rejected.eventId())).isFalse();
            assertThat(processedEvents.count()).isEqualTo(1);
        }
    }

    private static ConsumerRecord<String, OrderCreatedEvent> readFirstRecord(
            KafkaConsumer<String, OrderCreatedEvent> consumer, TopicPartition partition) {
        var partitions = List.of(partition);
        consumer.assign(partitions);
        consumer.seekToBeginning(partitions);
        long deadline = System.nanoTime() + DELIVERY_TIMEOUT.toNanos();
        while (System.nanoTime() < deadline) {
            var records = consumer.poll(Duration.ofMillis(250)).records(partition);
            if (!records.isEmpty()) {
                return records.getFirst();
            }
        }
        throw new AssertionError("No record received from " + partition + " within " + DELIVERY_TIMEOUT);
    }

    private static void awaitCommittedOffset(Admin admin, long expected) {
        await().alias("committed source offset " + expected).atMost(DELIVERY_TIMEOUT).untilAsserted(() -> {
            var offsets = admin.listConsumerGroupOffsets(GROUP).partitionsToOffsetAndMetadata()
                    .get(2, TimeUnit.SECONDS);
            assertThat(offsets).containsKey(ORDERS);
            assertThat(offsets.get(ORDERS).offset()).isEqualTo(expected);
        });
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Topics {
        @Bean
        KafkaAdmin.NewTopics orderDeliveryTopics() {
            return new KafkaAdmin.NewTopics(new NewTopic(ORDERS.topic(), 1, (short) 1),
                    new NewTopic(DEAD_LETTERS.topic(), 1, (short) 1));
        }
    }
}
