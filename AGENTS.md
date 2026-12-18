# AGENTS.md

## Project Overview

`order-events-service` is a portfolio-grade Spring Boot microservice that creates orders, persists them in PostgreSQL, publishes `OrderCreatedEvent` records to Kafka, and consumes those records idempotently.

Keep the project focused. It is meant to demonstrate event-driven reliability patterns without adding extra platforms, services, or orchestration layers.

## Architecture Summary

Runtime flow:

1. `POST /api/orders` validates the request.
2. `OrderService` persists the order.
3. `KafkaOrderProducer` publishes an `OrderCreatedEvent` to `order.created.v1`.
4. `KafkaOrderConsumer` consumes the event.
5. `processed_events` atomically claims event IDs with `ON CONFLICT DO NOTHING` so duplicate deliveries become successful no-ops.
6. Spring Kafka retries transient failures and publishes exhausted records to `order.created.v1.dlt`.

The current design intentionally does not implement a transactional outbox. Treat that as a deliberate scope boundary, not a missing feature.

## Architecture Fitness Tests

`ArchitectureTest` checks production bytecode with Enterprise Architecture Rules 1.0.0 and ArchUnit, including the generated MapStruct implementation. Maven Surefire runs it during `./mvnw clean verify`. To run it independently, use `./mvnw -Dtest=ArchitectureTest test`.

The layer rule requires each package selector and assigns every service package to one layer. Same-layer dependencies are allowed. The following table lists the permitted direct dependencies between layers. Package names are relative to `com.github.danielemasone.orderevents`.

| Layer | Package ownership | May depend on |
| --- | --- | --- |
| Bootstrap and configuration | Exact root and exact `config` | None |
| REST | Exact `api` | API DTO, Application |
| API DTO | `api.dto` and descendants | Domain |
| Application | `application` and descendants | API DTO, Domain, Mapping, Persistence |
| Domain | `domain` and descendants | None |
| Kafka | `infrastructure.kafka` and descendants | Application, Domain, Persistence |
| Mapping | `infrastructure.mapping` and descendants | API DTO, Domain, Persistence |
| Persistence | `infrastructure.persistence` and descendants | Domain |

`OrderService` accepts and returns API DTOs, uses MapStruct for conversions, and writes via the JPA repository inside its transaction. The Kafka consumer uses the idempotency repository directly. Keep these dependencies explicit when reviewing changes to the layer rules.

The domain may use only domain and `java.*` types. Application code publishes through the `EventPublisher` interface, whose dependencies are limited to domain and `java.*` types. Direct Apache Kafka, Spring Kafka, and Spring Boot Kafka dependencies belong in `infrastructure.kafka`.

When adding a production package, assign it to a layer and justify each new cross-layer direction. Keep required selectors and generated classes in scope. Use a separate rule only for a distinct invariant, and prove a new rule can detect a representative violation. Never weaken a rule or exclude a class to hide a regression.

## Tech Stack

- Java 21
- Maven
- Spring Boot Web, Validation, Actuator
- Spring Data JPA
- Spring Kafka
- PostgreSQL
- Flyway
- MapStruct
- springdoc-openapi
- JUnit Jupiter, Mockito, Spring Boot Test, Testcontainers
- JaCoCo
- Docker and Docker Compose
- GitHub Actions and GitHub Pages

## Build And Test Commands

Use Maven only:

```bash
./mvnw clean verify
./mvnw spring-boot:run
```

Useful checks:

```bash
docker compose config
docker build -t order-events-service:local .
```

On Windows PowerShell, use:

```powershell
.\mvnw.cmd clean verify
```

## Docker Commands

Run only infrastructure for local IDE development:

```bash
docker compose up -d postgres kafka
```

Run the full stack:

```bash
docker compose up --build
```

Do not commit Docker volumes, local environment files, logs, or temporary runtime output.

## Generated Documentation

All generated files must stay under `target`.

Expected Maven outputs after `./mvnw clean verify`:

- JaCoCo report: `target/site/jacoco/index.html`
- OpenAPI export: `target/generated-docs/openapi/openapi.json`
- Static OpenAPI documentation: `target/generated-docs/openapi/index.html`
- Static user guide documentation: `target/generated-docs/user-guide/index.html`
- GitHub Pages artifact: `target/pages`
- Published landing page copy: `target/pages/index.html`
- Published shared CSS and script: `target/pages/assets/site.css` and `target/pages/assets/site.js`
- Published user guide copy: `target/pages/docs/index.html`
- Published coverage copy: `target/pages/jacoco/index.html`
- Published OpenAPI documentation: `target/pages/openapi/index.html`
- Published OpenAPI copy: `target/pages/openapi/openapi.json`

The only committed HTML source file should be `src/site/index.html`. Shared CSS and theme behavior belong in `src/site/assets` so the landing page and generated user guide stay aligned.
Do not handwrite OpenAPI HTML pages; generate them from the OpenAPI specification with Maven.
Keep README as the project entry point and `docs/user-guide.md` as the only operational documentation source. Maven must generate the published user guide HTML under `target`; do not handwrite or commit generated guide HTML. Do not add more markdown docs unless there is a clear, documented reason.

## CI/CD And GitHub Pages

The workflow must stay explicit and small: run `./mvnw clean verify`, verify generated documentation files, validate Docker Compose, build the Docker image, and upload the Pages artifact only from `main`.

GitHub Pages must use the official GitHub Pages actions:

- `actions/configure-pages`
- `actions/upload-pages-artifact`
- `actions/deploy-pages`

Do not use third-party Pages deployment actions unless there is a clear, documented reason. The repository Pages source must be set to **GitHub Actions** in GitHub settings. Pull requests must build and validate the Pages artifact locally under `target/pages`, but must not upload or deploy it.

## Testing Strategy

Prefer behavior-focused tests over broad brittle coverage. The suite should cover:

- order creation service behavior
- REST validation
- mapper behavior
- Kafka producer interaction
- consumer idempotency and duplicate handling
- retry and DLT configuration
- repository persistence and Flyway migrations with PostgreSQL Testcontainers
- broker-backed Kafka publication, consumption, duplicate replay, and dead-letter delivery
- application context startup
- OpenAPI export and static documentation generation
- landing page documentation links

Do not add Arquillian unless there is a clear Java EE/Jakarta EE container-managed testing requirement. This is a Spring Boot service, so Spring Boot Test, MockMvc, Mockito, and Testcontainers are the appropriate default tools.

Keep Docker-backed tests mandatory in Maven verification. Keep the Kafka test image aligned with Docker Compose. Use bounded polling for asynchronous behavior and verify committed offsets before asserting that replay completed.

## Code Style Rules

- Keep package structure aligned with API, application, domain, infrastructure, and config boundaries.
- Put business decisions in services or infrastructure classes, not in MapStruct mappers.
- Use MapStruct only for DTO, domain, and entity transformations.
- Prefer expressive names and small methods over explanatory comments.
- Do not introduce new frameworks unless they directly improve correctness or maintainability.
- Keep changes scoped to the behavior being improved.

## JavaDoc And Comments

Public classes should have concise, meaningful JavaDoc explaining their responsibility and architectural role.

Add public method JavaDoc only when the method has non-trivial behavior, transactional relevance, idempotency semantics, retry semantics, side effects, or important trade-offs.

Avoid boilerplate comments such as getter/setter descriptions or restating obvious code.

## Generated Files Policy

Do not commit:

- `target/`
- generated MapStruct implementations
- JaCoCo reports
- OpenAPI exported JSON
- GitHub Pages publishable artifacts
- IDE metadata
- local Docker volumes
- logs or `.env` files

Keep generated sources under `target/generated-sources/annotations`.

## OpenAPI And Swagger

Runtime Swagger UI is available when the app is running:

```text
http://localhost:8080/swagger-ui.html
```

Runtime OpenAPI JSON is available at:

```text
http://localhost:8080/v3/api-docs
```

The build exports OpenAPI JSON through a Spring MockMvc test to:

```text
target/generated-docs/openapi/openapi.json
```

Maven generates static OpenAPI documentation from that JSON to:

```text
target/generated-docs/openapi/index.html
```

Maven copies both files to:

```text
target/pages/openapi/index.html
target/pages/openapi/openapi.json
```

The landing page must link to `./openapi/` for API documentation and `./openapi/openapi.json` for the raw spec. Do not commit generated OpenAPI output, and do not add Node or frontend build tooling for docs unless there is a clear technical reason.

## User Guide

The committed user guide source is:

```text
docs/user-guide.md
```

Maven renders it to:

```text
target/generated-docs/user-guide/index.html
target/pages/docs/index.html
```

The landing page and README must point users to `/docs/` for the generated HTML guide. Markdown is the source of truth, not the published Pages format.

## Kafka, Idempotency, Retry

The service assumes Kafka at-least-once delivery. Consumer idempotency is enforced through an atomic PostgreSQL insert into the `processed_events` table; do not replace it with a check-then-insert sequence.

Duplicates must be treated as successful no-ops so the listener can acknowledge the record. Persistence failures should propagate to Spring Kafka so retry and DLT handling remain centralized in `KafkaConfig`. Do not describe this design as exactly-once delivery.

Do not commit offsets before successful processing. Listener acknowledgment mode should continue to reflect that requirement.

## Rules For Future Agents

- Read the existing code before changing architecture.
- Keep Maven as the only build tool.
- Let the Spring Boot parent manage compatible dependencies and plugins; avoid redundant version overrides.
- Tomcat and Jackson BOM patch overrides address upstream security advisories beyond the parent baseline; reassess them with parent updates.
- Kafka JSON uses Jackson 3 serializers; preserve the existing event JSON contract and header-free type configuration.
- Dependency maintenance is manual. Do not add update bots, scheduled audits, or permanent version-update plugins.
- Keep generated output under `target`.
- Update README and the landing page when documentation links or generated artifact paths change.
- Update `docs/user-guide.md` when operational commands, runtime endpoints, or generated documentation paths change.
- Keep the generated user guide aligned with the landing page visual system and accessibility expectations.
- Validate with `./mvnw clean verify`, `docker compose config`, and Docker image build when relevant.
- Check `git status --short` before finishing.

## Do Not Add Without Clear Justification

- Arquillian
- transactional outbox
- Kubernetes
- extra microservices
- saga orchestration
- schema registry
- Avro or Protobuf schemas
- distributed tracing or metrics dashboard stacks
- frontend frameworks
- generated artifacts outside `target`
- committed build outputs or IDE files

## Versioned Tooling

Use Maven 3.10.0 through the Maven Wrapper
(`mvnw` / `mvnw.cmd`) with the `only-script` distribution.

Keep `.mvn/wrapper/maven-wrapper.properties` versioned.
Do not commit `maven-wrapper.jar`.
Keep `mvnw` checked out with LF line endings so Linux Docker builds can execute it from Windows worktrees.

Use `./mvnw clean verify` as the standard verification command.
