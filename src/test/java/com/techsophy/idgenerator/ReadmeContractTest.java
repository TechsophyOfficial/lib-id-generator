package com.techsophy.idgenerator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigInteger;
import java.time.Clock;
import java.time.Instant;
import org.junit.jupiter.api.Test;

/** Executes the claims made in README.md so the documentation cannot drift from the code. */
class ReadmeContractTest {

    private static final long DEFAULT_EPOCH = 1420070400000L;

    @Test
    void usageExampleWorksAsDocumented() {
        IdGenerator ids = new IdGeneratorImpl(7);
        long before = System.currentTimeMillis();
        long id = ids.nextLongId();
        long after = System.currentTimeMillis();

        ParsedId parsed = ids.parseToRecord(id);
        Instant createdAt = Instant.ofEpochMilli(parsed.timestamp());

        assertEquals(7, parsed.nodeId());
        assertTrue(createdAt.toEpochMilli() >= before && createdAt.toEpochMilli() <= after);
        assertEquals(DEFAULT_EPOCH, ids.getCustomEpoch());
        assertTrue(ids.nextId().compareTo(BigInteger.valueOf(id)) > 0);
    }

    @Test
    void defaultsMatchTheReadmeTable() {
        IdGeneratorImpl generator = new IdGeneratorImpl(1);
        assertEquals(5, generator.getMaxClockBackwardToleranceMillis());
        assertEquals(DEFAULT_EPOCH, generator.getCustomEpoch());
    }

    @Test
    void timestampRangeEndsIn2084WithTheDefaultEpoch() {
        long lastMillis = DEFAULT_EPOCH + ((1L << 41) - 1);
        assertEquals(2084, Instant.ofEpochMilli(lastMillis).atZone(java.time.ZoneOffset.UTC).getYear());
    }

    @Test
    void layoutMatchesTheReadmeDiagram() {
        TestClock clock = new TestClock(() -> DEFAULT_EPOCH + 5);
        long id = new IdGeneratorImpl(1023, DEFAULT_EPOCH, clock).nextLongId();
        assertEquals(5L << 22 | 1023L << 12, id);
        assertEquals(0, id >>> 63);
    }

    @Test
    void errorTableIsAccurate() {
        assertThrows(com.techsophy.idgenerator.exception.NodeLimitException.class, () -> new IdGeneratorImpl(1024));
        assertThrows(com.techsophy.idgenerator.exception.InvalidTimeException.class,
                () -> new IdGeneratorImpl(1, System.currentTimeMillis() + 60_000));
        assertThrows(IllegalArgumentException.class, () -> new IdGeneratorImpl(1, DEFAULT_EPOCH, Clock.systemUTC(), -1));
        assertThrows(IllegalArgumentException.class, () -> new IdGeneratorImpl(1).parseToRecord(-1L));
        assertThrows(IllegalArgumentException.class, () -> new IdGeneratorImpl(1).parseToRecord((BigInteger) null));
        assertThrows(NullPointerException.class, () -> new IdGeneratorImpl(1, DEFAULT_EPOCH, null));
    }
}
