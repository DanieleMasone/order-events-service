package com.github.danielemasone.orderevents.architecture;

import com.github.danielemasone.orderevents.OrderEventsApplication;
import com.github.danielemasone.orderevents.PostgresTestSupport;
import com.github.danielemasone.orderevents.api.OrderController;
import com.github.danielemasone.orderevents.api.dto.OrderResponse;
import com.github.danielemasone.orderevents.application.EventPublisher;
import com.github.danielemasone.orderevents.application.OrderService;
import com.github.danielemasone.orderevents.config.OpenApiConfig;
import com.github.danielemasone.orderevents.domain.OrderCreatedEvent;
import com.github.danielemasone.orderevents.infrastructure.kafka.KafkaConfig;
import com.github.danielemasone.orderevents.infrastructure.kafka.KafkaOrderConsumer;
import com.github.danielemasone.orderevents.infrastructure.kafka.KafkaOrderProducer;
import com.github.danielemasone.orderevents.infrastructure.mapping.OrderMapper;
import com.github.danielemasone.orderevents.infrastructure.mapping.OrderMapperImpl;
import com.github.danielemasone.orderevents.infrastructure.persistence.OrderEntity;
import com.github.danielemasone.orderevents.infrastructure.persistence.OrderRepository;
import com.github.danielemasone.orderevents.infrastructure.persistence.ProcessedEventRepository;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import io.github.danielemasone.archrules.LayerRules;
import io.github.danielemasone.archrules.LayerRules.Direction;
import io.github.danielemasone.archrules.LayerRules.Layer;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static io.github.danielemasone.archrules.PackageSelector.required;
import static org.assertj.core.api.Assertions.assertThat;

class ArchitectureTest {

    private static final String ROOT = "com.github.danielemasone.orderevents";
    private static final String APPLICATION_SCOPE = ROOT + "..";
    private static final String DOMAIN = ROOT + ".domain..";
    private static final String KAFKA = ROOT + ".infrastructure.kafka..";
    private static final JavaClasses PRODUCTION_CLASSES = new ClassFileImporter()
            .withImportOption(new ImportOption.DoNotIncludeTests())
            .importPackages(ROOT);

    @Test
    void importsProductionBytecodeIncludingTheGeneratedMapper() {
        List<String> expectedClasses = Stream.of(
                OrderEventsApplication.class, OpenApiConfig.class,
                OrderController.class, OrderResponse.class, OrderService.class, EventPublisher.class,
                OrderCreatedEvent.class, KafkaConfig.class, KafkaOrderProducer.class, KafkaOrderConsumer.class,
                OrderMapper.class, OrderMapperImpl.class,
                OrderEntity.class, OrderRepository.class, ProcessedEventRepository.class
        ).map(Class::getName).toList();

        assertThat(PRODUCTION_CLASSES)
                .as("production classes selected for architecture checks")
                .extracting(JavaClass::getName)
                .containsAll(expectedClasses)
                .doesNotContain(ArchitectureTest.class.getName(), PostgresTestSupport.class.getName());
    }

    @Test
    void productionPackagesFollowDeclaredLayerDirections() {
        LayerRules.enforce(APPLICATION_SCOPE, List.of(
                new Layer("Bootstrap and configuration", List.of(required(ROOT), required(ROOT + ".config"))),
                layer("REST", ROOT + ".api"),
                layer("API DTO", ROOT + ".api.dto.."),
                layer("Application", ROOT + ".application.."),
                layer("Domain", DOMAIN),
                layer("Kafka", KAFKA),
                layer("Mapping", ROOT + ".infrastructure.mapping.."),
                layer("Persistence", ROOT + ".infrastructure.persistence..")
        ), LayerRules.Mode.ALLOW_ONLY, List.of(
                new Direction("REST", "API DTO"),
                new Direction("REST", "Application"),
                new Direction("API DTO", "Domain"),
                new Direction("Application", "API DTO"),
                new Direction("Application", "Domain"),
                new Direction("Application", "Mapping"),
                new Direction("Application", "Persistence"),
                new Direction("Kafka", "Application"),
                new Direction("Kafka", "Domain"),
                new Direction("Kafka", "Persistence"),
                new Direction("Mapping", "API DTO"),
                new Direction("Mapping", "Domain"),
                new Direction("Mapping", "Persistence"),
                new Direction("Persistence", "Domain")
        )).check(PRODUCTION_CLASSES);
    }

    @Test
    void domainUsesOnlyJavaPlatformPackagesForExternalDependencies() {
        noClasses().that().resideInAPackage(DOMAIN)
                .should().dependOnClassesThat().resideOutsideOfPackages(APPLICATION_SCOPE, "java..")
                .as("domain classes may only use java.* packages outside the service")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void kafkaApisStayInsideTheKafkaAdapter() {
        noClasses().that().resideOutsideOfPackage(KAFKA)
                .should().dependOnClassesThat().resideInAnyPackage(
                        "org.apache.kafka..", "org.springframework.kafka..", "org.springframework.boot.kafka..")
                .as("only the Kafka adapter may directly use Kafka APIs")
                .check(PRODUCTION_CLASSES);
    }

    @Test
    void eventPublisherIsAnInterfaceUsingOnlyDomainAndJavaTypes() {
        classes().that().haveFullyQualifiedName(EventPublisher.class.getName())
                .should().beInterfaces()
                .andShould().onlyDependOnClassesThat().resideInAnyPackage(DOMAIN, "java..")
                .as("EventPublisher is an interface with a domain and java.* contract")
                .check(PRODUCTION_CLASSES);
    }

    private static Layer layer(String name, String packagePattern) {
        return new Layer(name, List.of(required(packagePattern)));
    }
}
