# Use Cases Specification: `lib-id-generator` (`v3.0` — Java 21 Snowflake Implementation Contract)

**Library:** `lib-id-generator` (`com.techsophy:id-generator`)  
**Target Stack:** Java 21 LTS · Pure JDK (Zero Runtime Dependencies) · Gradle 8.10.2 · JUnit 5 · JaCoCo · Maven Central Portal  
**Baseline Tag:** `legacy-v1-baseline` (`70ffb66`, Java 11 / Gradle 7.0 / artifact `2.0.0` — archived prior to modernization)  
**Modernization Branch:** `modernize/v2-java21-snowflake`  
**Related Specifications:**
* [GEMINI.md](../GEMINI.md) — Mandatory TDD, complexity, security, and migration rules
* [USE_CASES.md](../awgment-app-account/USE_CASES.md) (`v2.3` — `awgment-app-account` Implementation Contract)
* [IdGeneratorConfig.java](../awgment-app-account/src/main/java/com/techsophy/tsf/account/config/IdGeneratorConfig.java) — Spring Boot 3.3 consumer configuration (`awgment.id-generator.node-id`)

---

## 1. Explicit Engineering Guarantees, Trust Boundaries & Failure Assumptions

| # | Control Area | Defined Guarantee & Mechanism | Explicit Failure Assumption / Boundary |
| :--- | :--- | :--- | :--- |
| **1** | **64-Bit Positive Monotonic Snowflake Layout** | Generates strictly positive, time-ordered 63-bit values packed into a signed 64-bit `long` (`0` sign bit + `41`-bit ms timestamp + `10`-bit `nodeId` + `12`-bit sequence). Both `long nextLongId()` (zero-allocation primitive) and `BigInteger nextId()` (backward-compatible) emit identical numeric values. | Assumes at most `4,096` IDs per millisecond per `nodeId` (`2^12`) and an operational lifespan of `2^41 - 1` ms (~`69.73` years) from `customEpoch` (default `1420070400000L` / `2015-01-01T00:00:00Z` until `2084-09-07T15:47:35.551Z`). |
| **2** | **Clock-Rollback, Rollover & Epoch Overflow Safety** | Rejects `customEpoch` values ahead of current clock or overflowing `41` bits (`> (1L << 41) - 1`). Fixes the legacy `waitNextMillis` spin-loop bug by spinning until `currentTimestamp > lastTimestamp` (with `Thread.onSpinWait()`), preventing duplicate IDs if the OS clock steps backward during sequence rollover. Supports bounded NTP backward-drift tolerance (`maxClockBackwardToleranceMillis`, default `5 ms` or configurable `0+ ms`) before failing fast with `InvalidTimeException`. | Backward clock jumps exceeding `maxClockBackwardToleranceMillis` fail closed (`InvalidTimeException`) rather than risking duplicate ID emission; `Clock` injection enables deterministic unit testing without wall-clock sleeps. |
| **3** | **Container-Safe Multi-Replica `nodeId` Allocation** | Explicit `IdGeneratorImpl(long nodeId)` deterministically validates `0 <= nodeId <= 1023` (`NodeLimitException` otherwise). Zero-arg fallback `createNodeId()` fixes the legacy empty-MAC collapse (`"".hashCode() == 0`) by hashing non-empty hardware MACs (or falling back to `SecureRandom` when interfaces/MACs are unavailable or empty) with improved bit mixing into `0..1023`. | In Kubernetes/multi-pod deployments, operators MUST configure unique `awgment.id-generator.node-id` (`0..1023`, e.g., StatefulSet ordinal or lease coordinator); randomized fallback is collision-resistant only for small ephemeral counts, not a substitute for explicit pod IDs at scale. |
| **4** | **Java 21 Virtual-Thread-Friendly Concurrency** | Replaces `synchronized` method monitors and redundant `volatile` fields with a `ReentrantLock` (preventing Java 21 virtual-thread carrier pinning during `waitNextMillis` / NTP tolerance waits) and `Thread.onSpinWait()`. Exposes an `IdGenerator` interface alongside `IdGeneratorImpl` for clean DI and testing. | Uniqueness across multiple JVM processes requires distinct `nodeId` assignments (`0..1023`); a single instance supports high-throughput multi-threaded and virtual-thread contention with zero duplicates. |
| **5** | **Pure-JDK Dependency & Supply-Chain Security** | Zero runtime third-party dependencies (`java-library` / `java` module targeting Java 21 LTS) and pure JUnit 5 test dependencies (removing EOL `spring-boot-starter-test:2.7.3`). Purges committed `private.key.pgp.enc`, `gradle.properties.enc`, placeholder `gradle.properties`, personal PGP filename patterns in `.gitignore`, legacy CircleCI/OSSRH scripts, and fixes Maven POM `scm`/version metadata for Maven Central Portal. | Signing keys and publishing tokens are supplied strictly at release time via CI secret environment variables, never committed (encrypted or plaintext) to Git. |
| **6** | **ID Predictability & Authorization Boundary** | Snowflake IDs intentionally encode creation timestamp, `nodeId`, and sequence (`parse(long)` / `parseToRecord(long)` using unsigned `>>>` and negative-ID validation). Callers MUST NOT treat Snowflake IDs as opaque secrets, bearer tokens, session identifiers, or unauthenticated capability URLs. | Authorization and tenant isolation (OWASP API1 BOLA/IDOR) MUST be enforced server-side by consuming services (e.g., `awgment-app-account`); `lib-id-generator` guarantees uniqueness and monotonicity, not unpredictability. |

---

## 2. Actors & Consumers

| Actor / Consumer | Scope | Interaction / Mechanism | Primary Responsibilities |
| :--- | :--- | :--- | :--- |
| **`awgment-app-account` & Awgment Services** | JVM / Spring Boot 3.3+ | `IdGenerator` / `IdGeneratorImpl` bean (`IdGeneratorConfig`), `nextLongId()` / `nextId()` | Generates canonical 64-bit Snowflake primary keys for tenants, users, groups, trusted IdPs, outbox jobs, and security audit logs (`BIGINT`). |
| **Platform Operator / Kubernetes SRE** | Pods / StatefulSets | Sets `awgment.id-generator.node-id` (`0..1023`), monitors `getNodeId()` / `getCustomEpoch()` | Assigns deterministic collision-free `nodeId` values across replicas and configures NTP / clock-sync alerts. |
| **Library Maintainer / CI Pipeline** | Gradle 8.10.2 / GitHub Actions | `./gradlew check javadoc`, tag-gated Maven Central Portal publish | Enforces TDD (`>= 90%` instruction, `>= 85%` branch JaCoCo coverage), zero-secret hygiene, Javadoc quality, and signed artifact releases. |
| **Downstream Java 21 OSS Consumers** | Maven Central (`com.techsophy:id-generator`) | `IdGenerator`, `IdGeneratorImpl`, `ParsedId`, `parseToRecord()`, `parse()` | Integrates lightweight zero-dependency Snowflake ID generation and inspection into Java 21 applications. |

---

## 3. Normative 64-Bit Snowflake Layout, Public API & Compatibility Contract

### 3.1 Bit Layout Specification

| Bit Range (MSB → LSB) | Width | Field | Range / Encoding | Notes |
| :--- | :---: | :--- | :--- | :--- |
| **Bit 63** | `1` bit | Sign bit | Always `0` | Guarantees positive signed 64-bit `long` (`>= 0`) for PostgreSQL `BIGINT` and Java `long`. |
| **Bits 62..22** | `41` bits | Timestamp delta | `0 .. (2^41 - 1)` ms (`2,199,023,255,551` ms) | `Instant.now().toEpochMilli() - customEpoch` (default `customEpoch = 1420070400000L`, 2015-01-01T00:00:00Z; ~69.73 years). |
| **Bits 21..12** | `10` bits | `nodeId` | `0 .. 1023` (`(1L << 10) - 1`) | Assigned explicitly per replica or derived safely via container-safe `createNodeId()`. |
| **Bits 11..0** | `12` bits | `sequence` | `0 .. 4095` (`(1L << 12) - 1`) | Per-millisecond sequence counter; rolls over cleanly by waiting for `currentTimestamp > lastTimestamp`. |

### 3.2 Public API Contract & SemVer Compatibility (`3.0.0`)

| Type / Member | Signature / Contract | Compatibility & Behavior |
| :--- | :--- | :--- |
| **`IdGenerator`** *(new interface)* | `long nextLongId()`, `BigInteger nextId()`, `ParsedId parseToRecord(long id)`, `Map<String, Long> parse(long id)`, `long getNodeId()`, `long getCustomEpoch()` | Decouples consumers from concrete implementation for testing/mocking; implemented by `IdGeneratorImpl`. |
| **`ParsedId`** *(new Java 21 `record`)* | `public record ParsedId(long timestamp, long nodeId, long sequence)` | Immutable, type-safe decomposition result; validates non-negative component ranges. |
| **`IdGeneratorImpl` Constructors** | `IdGeneratorImpl()`, `IdGeneratorImpl(long nodeId)`, `IdGeneratorImpl(long nodeId, long customEpoch)`, plus `Clock` and `maxClockBackwardToleranceMillis` overloads | Preserves all existing `2.0.0` public constructors; validates `0 <= nodeId <= 1023`, `0 <= customEpoch <= clock.millis()`, and `maxClockBackwardToleranceMillis >= 0`. |
| **`nextLongId()` & `nextId()`** | `long nextLongId()` and `BigInteger nextId()` (`BigInteger.valueOf(nextLongId())`) | Zero-allocation `long` hot path; `nextId()` preserved for 100% source compatibility with `awgment-app-account`. |
| **`parseToRecord(long)` & `parse(long)`** | `ParsedId parseToRecord(long id)` / `ParsedId parseToRecord(BigInteger id)` / `Map<String, Long> parse(long id)` | Rejects `id < 0` (`IllegalArgumentException`); extracts timestamp using unsigned `id >>> (NODE_ID_BITS + SEQUENCE_BITS)`; `parse(long)` keeps legacy map keys (`"timeStamp"`, `"nodeId"`, `"sequence"`) as an unmodifiable map. |
| **Accessors & `toString()`** | `getNodeId()`, `getCustomEpoch()`, `getMaxClockBackwardToleranceMillis()`, `toString()` | Read-only diagnostics for startup logs and health/metrics; `toString()` retains backward-compatible prefix/fields. |
| **Domain Exceptions** | `InvalidTimeException`, `NodeLimitException` (`RuntimeException`) | Preserves package `com.techsophy.idgenerator.exception`, adds `serialVersionUID` and `(String, Throwable)` constructors. |

> **SemVer & Consumer Migration Note:** Upgrading baseline bytecode from Java 11 to **Java 21** and introducing hardened validation justifies bumping artifact version from `2.0.0` to **`3.0.0`** (with `-SNAPSHOT` resolved dynamically via `-PLIBRARY_VERSION` or Gradle defaults rather than hardcoded in `publishing.publications.maven`). Existing `awgment-app-account` call sites (`new IdGeneratorImpl()`, `new IdGeneratorImpl(nodeId)`, `idGenerator.nextId().longValue()`, `idGenerator.parse(long)`) remain source-compatible and can optionally adopt `IdGenerator` and `nextLongId()`.

---

## 4. High-Level Use Case Map

```mermaid
flowchart LR
    AccountSvc["awgment-app-account and Microservices"]
    Operator["Platform Operator and K8s SRE"]
    Maintainer["Library Maintainer and CI"]
    Consumer["Downstream Java 21 Consumers"]

    subgraph Core["Domain 1: Snowflake Core and Clock Safety"]
        UC_ID["UC-ID-01..04: Generation, Bounds, Clock Drift and Parsing"]
    end

    subgraph Node["Domain 2: Multi-Replica Node ID and Diagnostics"]
        UC_NODE["UC-NODE-01..03: Explicit Config, Container Fallback and Accessors"]
    end

    subgraph Concurrency["Domain 3: Public API and Virtual-Thread Concurrency"]
        UC_API["UC-API-01..02: IdGenerator Interface, Exceptions and ReentrantLock"]
    end

    subgraph Build["Domain 4: Build, Supply-Chain Security and Publishing"]
        UC_BLD["UC-BLD-01..03: Secret Purge, Gradle 8.10.2 Java 21 and CI"]
    end

    subgraph Quality["Domain 5: TDD Suite, Docs and Compatibility"]
        UC_QA["UC-QA-01..02: Deterministic and VT Tests, Javadoc, README and Downstream"]
    end

    AccountSvc --> UC_ID
    AccountSvc --> UC_NODE
    AccountSvc --> UC_API
    Operator --> UC_NODE
    Consumer --> UC_ID
    Consumer --> UC_API
    Consumer --> UC_QA
    Maintainer --> UC_BLD
    Maintainer --> UC_QA
```

---

## 5. Detailed Use Cases (`14` Total)

---

### Domain 1: Snowflake Core Algorithm, Bit-Layout & Clock Safety (`UC-ID` — 4 Use Cases)

#### `UC-ID-01`: Generate Unique Positive Monotonic 64-Bit Snowflake IDs (`nextLongId()` & `nextId()`)
* **Actor:** `awgment-app-account` / Downstream Java 21 Service
* **Main Flow:**
  1. Caller invokes `nextLongId()` (zero-allocation primitive) or `nextId()` (`BigInteger.valueOf(nextLongId())`).
  2. Generator computes `currentTimestamp = clock.millis() - customEpoch`, assigns or increments the 12-bit sequence (`0..4095`), and packs `(currentTimestamp << 22) | (nodeId << 12) | sequence`.
  3. Returns a strictly positive (`> 0`), monotonically non-decreasing unique 64-bit identifier with zero duplicates across sequential and concurrent invocations.

#### `UC-ID-02`: Validate `nodeId`, `customEpoch`, and 41-Bit Timestamp Overflow Bounds
* **Actor:** `IdGeneratorImpl` Constructor & Runtime Generator
* **Main Flow:**
  1. Constructor enforces `0 <= nodeId <= 1023` (throwing `NodeLimitException` on negative or `>= 1024` values), `customEpoch >= 0` and `customEpoch <= clock.millis()` (throwing `InvalidTimeException` if negative or in the future — eliminating the legacy `lastTimestamp == -1` first-call negative-ID bypass), and `maxClockBackwardToleranceMillis >= 0`.
  2. During ID generation, verifies `currentTimestamp <= MAX_TIMESTAMP` (`(1L << 41) - 1`).
  3. If `currentTimestamp > MAX_TIMESTAMP`, fails closed with `InvalidTimeException` rather than overflowing into the sign bit and emitting negative or colliding IDs.

#### `UC-ID-03`: Handle Sequence Rollover & Backward Clock Drift Safely
* **Actor:** High-Throughput Caller / OS Clock (NTP Adjustment)
* **Main Flow:**
  1. When 4,096 IDs are issued within the same millisecond (`sequence == 0` after masking `& 0xFFF`), `waitNextMillis(lastTimestamp)` loops with `Thread.onSpinWait()` until **`currentTimestamp > lastTimestamp`** (fixing the legacy `currentTimestamp == lastTimestamp` bug that exited early on backward clock steps and produced duplicate IDs).
  2. When `currentTimestamp < lastTimestamp`, if the backward offset `lastTimestamp - currentTimestamp <= maxClockBackwardToleranceMillis`, the generator waits safely until `currentTimestamp >= lastTimestamp` (advancing sequence or waiting to the next millisecond).
  3. If the backward offset exceeds `maxClockBackwardToleranceMillis`, throws `InvalidTimeException` immediately without mutating `lastTimestamp` or `sequence`.
  4. Accepts an injectable `java.time.Clock` (default `Clock.systemUTC()`) so clock-skew and rollover edge cases are deterministically testable.

#### `UC-ID-04`: Parse & Inspect Snowflake IDs Safely (`parse(long)` & `ParsedId`)
* **Actor:** Diagnostics / Testing / Downstream Consumer
* **Main Flow:**
  1. `parseToRecord(long id)` (and `parseToRecord(BigInteger id)`) rejects negative values (`id < 0` → `IllegalArgumentException`) and null `BigInteger` (`Objects.requireNonNull` / `IllegalArgumentException`).
  2. Extracts `timestamp = (id >>> (NODE_ID_BITS + SEQUENCE_BITS)) + customEpoch` using unsigned right-shift `>>>`, `nodeId = (id >>> SEQUENCE_BITS) & MAX_NODE_ID`, and `sequence = id & MAX_SEQUENCE`.
  3. Returns immutable `ParsedId(timestamp, nodeId, sequence)`.
  4. Legacy `Map<String, Long> parse(long id)` delegates to `parseToRecord(id)` and returns an unmodifiable map preserving `"timeStamp"`, `"nodeId"`, and `"sequence"` keys.

---

### Domain 2: Multi-Replica Node ID Resolution & Observability (`UC-NODE` — 3 Use Cases)

#### `UC-NODE-01`: Deterministic Explicit Node ID Configuration for Multi-Replica Deployments
* **Actor:** Platform Operator / `awgment-app-account` (`IdGeneratorConfig`)
* **Main Flow:**
  1. Service configures `awgment.id-generator.node-id` (`0..1023`) per pod/replica and constructs `new IdGeneratorImpl(nodeId)`.
  2. Generator validates and locks `this.nodeId = nodeId`.
  3. All generated IDs deterministically embed `nodeId` in bits `21..12`, guaranteeing zero cross-replica collisions even under simultaneous peak load (`4,096` IDs/ms per pod).

#### `UC-NODE-02`: Container-Safe Fallback Node ID Generation (`createNodeId()`)
* **Actor:** Ephemeral / Local / Zero-Arg `new IdGeneratorImpl()` Caller
* **Main Flow:**
  1. When constructed without an explicit `nodeId`, iterates `NetworkInterface.getNetworkInterfaces()`, handles `null` enumerations or exceptions safely, and collects non-empty hardware MAC bytes.
  2. If non-empty MAC material exists, hashes it with a well-distributed mixer (e.g., SHA-256 / Murmur-style avalanche mix across all bits, not raw `String.hashCode()`) masked to `0..1023`.
  3. **Empty-MAC Guard:** If no non-empty hardware MAC addresses exist (fixing the legacy bug where `"".hashCode() == 0` forced every container replica onto `nodeId = 0`), falls back to `SecureRandom` (`nextInt(MAX_NODE_ID + 1)`) so replicas do not deterministically collapse to `0`.

#### `UC-NODE-03`: Expose Read-Only Configuration Accessors & Diagnostic Metadata
* **Actor:** Consuming Service / Startup Health Diagnostics
* **Main Flow:**
  1. Exposes `long getNodeId()`, `long getCustomEpoch()`, and `long getMaxClockBackwardToleranceMillis()`.
  2. Preserves `toString()` diagnostic formatting including bit-widths, `customEpoch`, and `nodeId` (without exposing any sensitive environment data).
  3. Allows `awgment-app-account` and operators to log or export the active `nodeId` at startup to verify multi-replica isolation.

---

### Domain 3: Public API Design & Virtual-Thread Concurrency (`UC-API` — 2 Use Cases)

#### `UC-API-01`: Introduce `IdGenerator` Interface & Harden Exception Contracts
* **Actor:** Library Consumer / Service Developer
* **Main Flow:**
  1. Defines `com.techsophy.idgenerator.IdGenerator` implemented by `IdGeneratorImpl`, enabling clean interface-based injection and stubbing without Mockito static mocks.
  2. Hardens `InvalidTimeException` and `NodeLimitException` with explicit `serialVersionUID` and `(String message, Throwable cause)` constructors alongside existing `(String message)` constructors.
  3. Removes wildcard `java.util.*` imports and untyped raw collections across main and test sources.

#### `UC-API-02`: Virtual-Thread-Friendly Concurrency & High-Throughput Contention Safety
* **Actor:** Java 21 Service Using Platform or Virtual Threads
* **Main Flow:**
  1. Replaces `synchronized` on `nextId()` with a `private final ReentrantLock lock = new ReentrantLock()` protecting `lastTimestamp` and `sequence` inside a `try / finally` block.
  2. Removes redundant `volatile` modifiers on `lastTimestamp` and `sequence` (all reads/writes are guarded by `lock`).
  3. Uses `Thread.onSpinWait()` inside millisecond wait loops, avoiding Java 21 virtual-thread carrier pinning under high concurrent contention.

---

### Domain 4: Build Modernization, Supply-Chain Security & Publishing (`UC-BLD` — 3 Use Cases)

#### `UC-BLD-01`: Purge Committed Encrypted PGP Keys, Credentials & Legacy Secrets Hygiene
* **Actor:** Platform Security Engineer / Maintainer
* **Main Flow:**
  1. Removes `private.key.pgp.enc` and `gradle.properties.enc` from the repository (flagging any previously encrypted PGP keypair / OSSRH password in `legacy-v1-baseline` as retired).
  2. Removes placeholder `gradle.properties` (`Passpharse` typo) and scrubs the committed personal PGP filename pattern from `.gitignore`, replacing `.gitignore` with clean Gradle/IDE/OS rules (including `.DS_Store`, `*.pgp`, `*.gpg`, `*.enc`, `.env`).
  3. Ensures signing and publishing credentials are read exclusively from CI/environment variables (`ORG_GRADLE_PROJECT_signingKey`, `ORG_GRADLE_PROJECT_signingPassword`, Maven Central Portal tokens) only when publishing tasks are requested (`signing.required` conditional).

#### `UC-BLD-02`: Upgrade Gradle `8.10.2`, Java 21 Toolchain, Pure JUnit 5 & Fixed POM/JaCoCo Config
* **Actor:** Maintainer / Build System
* **Main Flow:**
  1. Upgrades Gradle wrapper (`gradle-wrapper.properties`, `gradle-wrapper.jar`, `gradlew`) to `8.10.2` (compatible with Java 21 and aligned with `awgment-app-account`).
  2. Configures Java 21 toolchain (`JavaLanguageVersion.of(21)`), `-parameters -Xlint:deprecation -Xlint:unchecked`, `withJavadocJar()`, and `withSourcesJar()`.
  3. Removes EOL `org.springframework.boot:spring-boot-starter-test:2.7.3`, replacing it with pure JUnit 5 (`org.junit.jupiter:junit-jupiter` via `junit-bom`), leaving zero Spring or third-party runtime dependencies.
  4. Fixes `build.gradle` defects: replaces `xml.enabled true` with `xml.required = true`, adds explicit JaCoCo branch + instruction minimums (`0.85` branch / `0.90` instruction), removes hardcoded `version = '2.0.0'` inside `MavenPublication` (using safe `LIBRARY_VERSION` fallback such as `3.0.0-SNAPSHOT` so `version.endsWith('SNAPSHOT')` never throws `NPE`), and moves `scm { ... }` out of `developers { ... }` directly under `pom { ... }`.

#### `UC-BLD-03`: Modernize CI Workflow (GitHub Actions) & Tag-Gated Maven Central Portal Publishing
* **Actor:** CI Pipeline / Release Engineer
* **Main Flow:**
  1. Retires `.circleci/config.yml` (`cimg/openjdk:11.0.11`, OpenSSL MD5 `-k` decryption, lexicographic `git tag | tail -1`, and sunset `s01.oss.sonatype.org` OSSRH endpoints).
  2. Adds `.github/workflows/ci.yml` running on Temurin/JDK 21 to execute `./gradlew check javadoc` on every PR and push to `main` / `modernize/v2-java21-snowflake`, plus secret/hygiene checks.
  3. Configures tag-gated publishing (or manual release workflow) compatible with Maven Central Portal / `publishToMavenLocal` without leaking credentials or auto-releasing untagged snapshot builds.

---

### Domain 5: Comprehensive TDD Suite, Documentation & Downstream Verification (`UC-QA` — 2 Use Cases)

#### `UC-QA-01`: Exhaustive Deterministic, Boundary, Fault-Injection & Virtual-Thread Concurrency TDD Suite
* **Actor:** Maintainer / CI Quality Gate
* **Main Flow:**
  1. Writes unit tests first covering every boundary (`nodeId` `-1`, `0`, `1023`, `1024`, `Long.MIN_VALUE`, `Long.MAX_VALUE`; `customEpoch` negative, exact `clock.millis()`, `clock.millis() + 1`; 41-bit `MAX_TIMESTAMP` vs `MAX_TIMESTAMP + 1` overflow; `maxClockBackwardToleranceMillis < 0`).
  2. Uses injectable mutable/scripted `Clock` to deterministically test sequence exhaustion (`4,096+` IDs in a single ms rolling into `ms + 1`), backward clock jump **during** sequence rollover (verifying zero duplicates), NTP tolerance within limit vs `InvalidTimeException` beyond limit, and `parseToRecord`/`parse` negative-ID and round-trip invariants.
  3. Verifies `createNodeId()` under mocked/simulated empty/null `NetworkInterface` enumeration and high-throughput concurrency across both fixed platform thread pools and Java 21 `Executors.newVirtualThreadPerTaskExecutor()`, achieving `>= 90%` instruction and `>= 85%` branch JaCoCo coverage (`./gradlew check`).

#### `UC-QA-02`: Complete Javadoc, Developer `README.md` & `awgment-app-account` Compatibility Verification
* **Actor:** Developer / Downstream Service Integrator
* **Main Flow:**
  1. Documents all public classes, interfaces, records, constructors, methods, exceptions, and bit-layout invariants with clean Javadoc passing `./gradlew javadoc` with zero errors/warnings.
  2. Rewrites `README.md` with: 64-bit bit-layout diagram, Java 21 / Gradle coordinates, `IdGenerator` usage (`nextLongId()`, `nextId()`, `parseToRecord()`), Kubernetes/multi-replica `nodeId` allocation guidance (`awgment.id-generator.node-id`), clock-drift & ID-predictability security notes, and local build/publish instructions.
  3. Verifies downstream compatibility by running `./gradlew publishToMavenLocal` and confirming `awgment-app-account` compiles and passes `IdGeneratorConfigTest` against the updated artifact contract.

---

## 6. Decommissioned Legacy Assets & Defects Inventory (`legacy-v1-baseline`)

| Legacy Artifact / Defect (`lib-id-generator`) | Reason for Decommissioning / Remediation | Modernized Replacement |
| :--- | :--- | :--- |
| `private.key.pgp.enc` & `gradle.properties.enc` | Committed encrypted signing key & credentials decrypted via legacy `openssl enc -aes-256-cbc -k` (weak MD5 KDF, unquoted CLI passphrase) | Removed from Git; signing keys injected solely via CI secrets when publishing; legacy keypair flagged retired |
| `gradle.properties` (`Passpharse` placeholder) & personal PGP entry in `.gitignore` | Placeholder signing config + personal PGP filename leak in `.gitignore` | Removed placeholder file; clean `.gitignore` ignoring `*.pgp`, `*.gpg`, `*.enc`, `.DS_Store`, `.env` |
| `.circleci/config.yml` (`cimg/openjdk:11.0.11`) | EOL Java 11 CI config, broken `git tag \| tail -1` sorting, auto-releasing on untagged `main`, sunset OSSRH URLs | Replaced with `.github/workflows/ci.yml` on JDK 21 + tag-gated Maven Central Portal publishing |
| `gradle/wrapper/*` (`7.0`) & `build.gradle` Java 11 / `spring-boot-starter-test:2.7.3` | Incompatible with Java 21; drags EOL Spring Boot 2.7 test stack into pure-Java library; `xml.enabled true` fails Gradle 8; `version = null` NPE; hardcoded `version = '2.0.0'`; `scm` nested under `developers` | Gradle `8.10.2`, Java 21 toolchain, pure `junit-jupiter` test dependencies, `xml.required = true`, safe `3.0.0-SNAPSHOT` default, valid POM `scm`, JaCoCo instruction + branch gates |
| `IdGeneratorImpl.waitNextMillis()` (`==` loop) & `-1` initial `lastTimestamp` | Clock stepping backward during sequence rollover exits spin loop early and produces **duplicate IDs**; future `customEpoch` at `now + 1` bypasses check and produces **negative IDs** | Loop `while (currentTimestamp <= lastTimestamp)` with `Thread.onSpinWait()`; validate `customEpoch` & 41-bit overflow; injectable `Clock` + bounded NTP tolerance |
| `IdGeneratorImpl.createNodeId()` (`"".hashCode() == 0`) | Containers without MAC addresses silently produce empty `StringBuilder`, hashing to `0` across every pod (`nodeId = 0` collision); poor 10-bit hash spread | Empty-MAC guard falling back to `SecureRandom`; improved bit-mixing; explicit `nodeId` guidance in `README.md` |
| `IdGeneratorImpl.parse(long)` (`>>` signed shift, no negative check) & `BigInteger`-only `nextId()` | Arithmetic shift corrupts sign-extended inputs; accepts negative IDs silently; forces `BigInteger` allocation on every ID despite callers calling `.longValue()` | Unsigned `>>>` + `id < 0` validation; `ParsedId` record + `parseToRecord()`; zero-allocation `long nextLongId()`; `IdGenerator` interface; `ReentrantLock` |

---

## 7. Complete Use Case Traceability Matrix (`14` Use Cases)

| Domain | Count | Use Case IDs | Primary Artifacts / Interfaces |
| :--- | :---: | :--- | :--- |
| **1. Snowflake Core & Clock Safety** | 4 | `UC-ID-01` .. `UC-ID-04` | `IdGeneratorImpl`, `ParsedId`, `Clock`, `waitNextMillis`, `parseToRecord`, `parse` |
| **2. Multi-Replica Node ID & Diagnostics** | 3 | `UC-NODE-01` .. `UC-NODE-03` | `IdGeneratorImpl(long)`, `createNodeId()`, `getNodeId()`, `getCustomEpoch()` |
| **3. Public API & VT Concurrency** | 2 | `UC-API-01` .. `UC-API-02` | `IdGenerator`, `InvalidTimeException`, `NodeLimitException`, `ReentrantLock` |
| **4. Build, Supply-Chain & Publishing** | 3 | `UC-BLD-01` .. `UC-BLD-03` | `build.gradle`, `gradle-wrapper.properties`, `.gitignore`, `.github/workflows/ci.yml` |
| **5. TDD Suite, Docs & Compatibility** | 2 | `UC-QA-01` .. `UC-QA-02` | `IdGeneratorImplTest`, JaCoCo verification, Javadoc, `README.md`, `awgment-app-account` |
| **Total** | **14** | | |

---

## 8. Mandatory Correctness, Concurrency, Security & Downstream Release Gate (`6` Acceptance Scenarios)

Every modernization deliverable on `modernize/v2-java21-snowflake` MUST pass automated verification across all 6 scenarios before release sign-off:

1. **Zero-Secret & Supply-Chain Hygiene Gate:** Repository check confirms zero committed `*.enc` key/credential files, zero placeholder signing credentials (`gradle.properties`), zero personal PGP identifiers in `.gitignore`, zero Spring Boot / EOL dependencies in runtime or test classpaths, and valid generated POM XML (`scm` directly under `project`, dynamic version).
2. **Core Algorithm, Epoch & 41-Bit Overflow Boundary Gate:** Automated unit tests confirm `nodeId` bounds (`0` and `1023` succeed; `-1`, `1024`, and `Long.MAX_VALUE` throw `NodeLimitException`), future `customEpoch` (`now + 1`) throws `InvalidTimeException` (eliminating negative-ID regression), and `MAX_TIMESTAMP + 1` throws `InvalidTimeException` prior to sign-bit overflow.
3. **Sequence Rollover & Clock-Rollback Fault-Injection Gate:** Deterministic `Clock` tests verify generating `>= 4,096` IDs within the same millisecond rolls over cleanly to `ms + 1`, injecting a backward clock step **during** `waitNextMillis` rollover produces zero duplicate IDs, backward drift within `maxClockBackwardToleranceMillis` recovers cleanly, and drift beyond tolerance fails closed with `InvalidTimeException`.
4. **Container-Safe Node ID Fallback & Deterministic Config Gate:** Tests verify null/empty `NetworkInterface` enumeration falls back to randomized `0..1023` values rather than deterministic `0`, and explicit `nodeId` values round-trip accurately through `getNodeId()`, `nextLongId()`, `nextId()`, `parseToRecord(long)`, and `parse(long)` (with negative IDs rejected).
5. **High-Contention Platform & Virtual-Thread Concurrency Gate:** Multi-threaded stress tests using both platform thread pools and Java 21 `Executors.newVirtualThreadPerTaskExecutor()` generate thousands of concurrent IDs with zero duplicates, strictly positive values, per-call monotonicity, and `./gradlew check` passing `>= 90%` instruction and `>= 85%` branch JaCoCo coverage.
6. **Documentation, Javadoc & Downstream `awgment-app-account` Compatibility Gate:** `./gradlew clean check javadoc publishToMavenLocal` completes cleanly with zero warnings, `README.md` documents the 64-bit contract and multi-replica `nodeId` operations, and `awgment-app-account` compiles and passes `IdGeneratorConfigTest` against the updated library contract.
