package com.techsophy.idgenerator;

import com.techsophy.idgenerator.exception.InvalidTimeException;
import com.techsophy.idgenerator.exception.NodeLimitException;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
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
    void nextIdIsUniqueAcrossSequenceRollover() {
        // 20,000 rapid calls exceed the 4,096 IDs/ms sequence space and exercise the rollover wait.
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
