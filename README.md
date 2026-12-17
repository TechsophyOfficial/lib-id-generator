# id-generator

A small, dependency-free Java library that generates unique, time-ordered 64-bit
[Snowflake](https://en.wikipedia.org/wiki/Snowflake_ID) identifiers.

- **Java 21**, no runtime dependencies (pure JDK).
- Thread-safe, and safe on virtual threads (`ReentrantLock`, no `synchronized`).
- IDs are non-negative `long` values that increase with every call on one generator.
- Testable clock (`java.time.Clock`) and a configurable clock-drift tolerance.

## Coordinates

```groovy
// Gradle
implementation 'com.techsophy:id-generator:3.0.0'
```

```xml
<!-- Maven -->
<dependency>
  <groupId>com.techsophy</groupId>
  <artifactId>id-generator</artifactId>
  <version>3.0.0</version>
</dependency>
```

## ID layout

```
 63      62                    22 21         12 11          0
+---+------------------------+-------------+--------------+
| 0 |  41-bit timestamp      | 10-bit node | 12-bit seq   |
+---+------------------------+-------------+--------------+
      ms since customEpoch     0..1023       0..4095
```

| Field     | Bits | Range     | Notes                                                    |
|-----------|------|-----------|----------------------------------------------------------|
| sign      | 1    | always 0  | IDs are never negative                                   |
| timestamp | 41   | ~69 years | milliseconds since `customEpoch` (default 2015-01-01 UTC)|
| node ID   | 10   | 0..1023   | must be unique per running generator                     |
| sequence  | 12   | 0..4095   | up to 4,096 IDs per millisecond per node                 |

With the default epoch the timestamp range is exhausted in 2084.

## Usage

```java
import com.techsophy.idgenerator.IdGenerator;
import com.techsophy.idgenerator.IdGeneratorImpl;
import com.techsophy.idgenerator.ParsedId;

IdGenerator ids = new IdGeneratorImpl(7);        // node 7, default epoch

long id = ids.nextLongId();                      // no allocation, preferred
java.math.BigInteger same = ids.nextId();        // same value, for 2.x source compatibility

ParsedId parsed = ids.parseToRecord(id);         // timestamp, nodeId, sequence
java.time.Instant createdAt = java.time.Instant.ofEpochMilli(parsed.timestamp()); // already absolute (epoch added)
```

### Constructors

| Constructor | Use |
|-------------|-----|
| `IdGeneratorImpl()` | node ID derived from the host's MAC addresses (see below) |
| `IdGeneratorImpl(long nodeId)` | explicit node ID, default epoch |
| `IdGeneratorImpl(long nodeId, long customEpoch)` | custom epoch (ms since 1970) |
| `IdGeneratorImpl(long nodeId, long customEpoch, Clock clock)` | injectable clock, for tests |
| `IdGeneratorImpl(long nodeId, long customEpoch, Clock clock, long maxClockBackwardToleranceMillis)` | custom clock-drift tolerance (default 5 ms) |

### Errors

| Exception | When |
|-----------|------|
| `NodeLimitException` | node ID is outside 0..1023 |
| `InvalidTimeException` | epoch is negative or in the future; the clock is before the epoch; the clock moved backwards by more than the tolerance; the 41-bit range is exhausted |
| `IllegalArgumentException` | negative tolerance; negative or `null` ID passed to `parseToRecord` |
| `NullPointerException` | `null` clock |

A failed `nextLongId()` call leaves the generator unchanged, so it is safe to retry.

## Choosing a node ID (Kubernetes and multiple replicas)

Two generators that share a node ID can produce the same ID. **Give every running
instance its own node ID.**

- **Recommended:** set it explicitly per instance. In `awgment-app-account` this is the
  `awgment.id-generator.node-id` property, which maps to `new IdGeneratorImpl(nodeId)`.
  - On a Kubernetes `StatefulSet`, use the pod ordinal (`app-0` gives `0`, `app-1` gives `1`).
  - With a `Deployment`, hand out IDs from a registry (database row, lease, config map).
- **Fallback:** with no explicit node ID, the library hashes the host's sorted MAC addresses
  (SHA-256) into 0..1023. Containers often have no usable MAC, so it then picks a random node
  ID. A hash or random choice can **collide**: with 10 bits, two instances have about a
  1-in-1,024 chance of colliding. Use it for development only.
- The node ID of a generator is available from `getNodeId()`. Log it at startup.

## Clock behaviour

- Within one millisecond, IDs use the sequence. After 4,096 IDs the generator waits for the
  next millisecond.
- If the clock steps **backwards** by no more than `maxClockBackwardToleranceMillis` (default
  5 ms, typical NTP slew), the call waits for the clock to catch up.
- A larger step throws `InvalidTimeException` immediately instead of risking duplicates.
- Keep NTP/chrony running and prefer slewing over stepping.
- Restarting a node right after a large backward clock step can reuse timestamps. Do not
  reuse a node ID until the clock has passed the last time the previous holder ran.

## Security notes

- IDs are **not secrets**. Anyone holding an ID can read the creation time, node and
  sequence, and nearby IDs are easy to guess. Do not use them as access tokens, and enforce
  authorisation on every lookup (do not rely on an unguessable ID).
- IDs from different nodes are ordered by time only to millisecond precision, not strictly.

## Upgrading from 2.0.0

- Source compatible: all 2.0.0 constructors and `nextId()` still work.
- New: the `IdGenerator` interface, `nextLongId()`, `parseToRecord(...)`, `ParsedId`, and the
  accessors `getNodeId()`, `getCustomEpoch()`, `getMaxClockBackwardToleranceMillis()`.
- Behaviour changes: a future or negative `customEpoch` now throws `InvalidTimeException`;
  a backward clock step beyond 5 ms now throws; the no-argument constructor derives a
  different node ID than 2.0.0 (explicit node IDs are unaffected).
- Requires Java 21.

## Building

```bash
./gradlew clean check javadoc publishToMavenLocal
```

`check` runs the tests and enforces JaCoCo coverage of at least 90% (instructions) and 85%
(branches). `javadoc` fails on any warning. `publishToMavenLocal` installs the library
(version `3.0.0-SNAPSHOT` unless `-PLIBRARY_VERSION=...` is given) into `~/.m2`, so a
consuming project can use it with `mavenLocal()`.

## Releasing

Push a tag `vX.Y.Z`. The `release` workflow builds, signs and uploads the bundle to the
Maven Central Portal as a user-managed deployment, so a maintainer finishes the release by clicking *Publish* in the Portal. It needs the repository secrets `SIGNING_KEY`, `SIGNING_PASSWORD`,
`CENTRAL_PORTAL_USERNAME` and `CENTRAL_PORTAL_PASSWORD` in the `release` environment.

## License

See [LICENSE](LICENSE).
