package com.techsophy.idgenerator;

import com.techsophy.idgenerator.exception.InvalidTimeException;
import com.techsophy.idgenerator.exception.NodeLimitException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.math.BigInteger;
import java.time.Instant;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

class IdGeneratorImplTest {

    private final IdGeneratorImpl idGenerator = new IdGeneratorImpl();

    @Test
    void nextIdTest() {
        BigInteger prev = idGenerator.nextId();
        Assertions.assertNotEquals(prev, idGenerator.nextId());
    }

    @Test
    void sequenceRolloverWaitsForNextMillisecond() throws ReflectiveOperationException {
        // Deterministic on any machine speed: put the generator at the last sequence of the current
        // millisecond so the next call must roll over. Retries only guard against the millisecond
        // ticking between setup and the call. Replaced by an injectable Clock in a later PR.
        IdGeneratorImpl generator = new IdGeneratorImpl(9);
        Field lastTimestamp = IdGeneratorImpl.class.getDeclaredField("lastTimestamp");
        Field minSequence = IdGeneratorImpl.class.getDeclaredField("minSequence");
        lastTimestamp.setAccessible(true);
        minSequence.setAccessible(true);
        boolean rolledOver = false;
        for (int attempt = 0; attempt < 1_000 && !rolledOver; attempt++) {
            long now = Instant.now().toEpochMilli() - 1420070400000L;
            lastTimestamp.setLong(generator, now);
            minSequence.setLong(generator, 4095L);
            Map<String, Long> parsed = generator.parse(generator.nextId().longValue());
            long newTimestamp = parsed.get("timeStamp") - 1420070400000L;
            if (newTimestamp > now) {
                Assertions.assertEquals(0L, parsed.get("sequence"));
                rolledOver = true;
            }
        }
        Assertions.assertTrue(rolledOver, "Sequence rollover into the next millisecond was never observed");
    }

    @Test
    void sequenceIncrementsWithinSameMillisecond() throws ReflectiveOperationException {
        IdGeneratorImpl generator = new IdGeneratorImpl(9);
        Field lastTimestamp = IdGeneratorImpl.class.getDeclaredField("lastTimestamp");
        Field minSequence = IdGeneratorImpl.class.getDeclaredField("minSequence");
        lastTimestamp.setAccessible(true);
        minSequence.setAccessible(true);
        boolean incremented = false;
        for (int attempt = 0; attempt < 1_000 && !incremented; attempt++) {
            long now = Instant.now().toEpochMilli() - 1420070400000L;
            lastTimestamp.setLong(generator, now);
            minSequence.setLong(generator, 7L);
            Map<String, Long> parsed = generator.parse(generator.nextId().longValue());
            if (parsed.get("timeStamp") - 1420070400000L == now) {
                Assertions.assertEquals(8L, parsed.get("sequence"));
                incremented = true;
            }
        }
        Assertions.assertTrue(incremented, "Same-millisecond sequence increment was never observed");
    }

    @Test
    void nextIdIsUniqueAcrossManyCalls() {
        IdGeneratorImpl generator = new IdGeneratorImpl(5);
        Set<BigInteger> ids = new HashSet<>();
        BigInteger previous = BigInteger.ZERO;
        for (int i = 0; i < 20_000; i++) {
            BigInteger id = generator.nextId();
            Assertions.assertTrue(id.compareTo(previous) > 0, "IDs must be strictly increasing");
            Assertions.assertTrue(ids.add(id), "Duplicate ID generated");
            previous = id;
        }
    }

    @Test
    void parseTest() {
        Map<String, Long> expected = Map.of(
                "timeStamp", 1420070400000L,
                "sequence", 57L,
                "nodeId", 3L);
        Assertions.assertEquals(expected, idGenerator.parse(12345));
    }

    @Test
    void parseRoundTripsGeneratedId() {
        IdGeneratorImpl generator = new IdGeneratorImpl(42);
        Map<String, Long> parsed = generator.parse(generator.nextId().longValue());
        Assertions.assertEquals(42L, parsed.get("nodeId"));
    }

    @Test
    void toStringTest() {
        IdGeneratorImpl id = new IdGeneratorImpl(123);
        Assertions.assertEquals("Snowflake Settings [EPOCH_BITS=41, NODE_ID_BITS=10, SEQUENCE_BITS=12, CUSTOM_EPOCH=1420070400000, NodeId=123]", id.toString());
    }

    @Test
    void nodeLimitExceptionTest() {
        Assertions.assertThrows(NodeLimitException.class, () -> new IdGeneratorImpl(-1, 1420070400000L));
        Assertions.assertThrows(NodeLimitException.class, () -> new IdGeneratorImpl(1024));
    }

    @Test
    void nodeIdBoundsAreAccepted() {
        Assertions.assertDoesNotThrow(() -> new IdGeneratorImpl(0));
        Assertions.assertDoesNotThrow(() -> new IdGeneratorImpl(1023));
    }

    @Test
    void invalidTimeExceptionTest() {
        IdGeneratorImpl id = new IdGeneratorImpl(123, 23614304021729L);
        Assertions.assertThrows(InvalidTimeException.class, id::nextId);
    }
}
