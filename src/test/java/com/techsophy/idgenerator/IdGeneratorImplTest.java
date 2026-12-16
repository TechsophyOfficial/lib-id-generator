package com.techsophy.idgenerator;

import com.techsophy.idgenerator.exception.InvalidTimeException;
import com.techsophy.idgenerator.exception.NodeLimitException;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.net.SocketException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdGeneratorImplTest {

    private static final long EPOCH = 1420070400000L;
    private static final long BASE = EPOCH + 1_000L;

    private static IdGeneratorImpl generator(long nodeId, AtomicLong now) {
        return new IdGeneratorImpl(nodeId, EPOCH, new TestClock(now::get));
    }

    // ---- generation -------------------------------------------------------------------------

    @Test
    void nextIdTest() {
        IdGeneratorImpl generator = new IdGeneratorImpl();
        BigInteger prev = generator.nextId();
        assertNotEquals(prev, generator.nextId());
    }

    @Test
    void nextLongIdPacksTimestampNodeAndSequence() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = generator(5, now);

        long first = generator.nextLongId();
        long second = generator.nextLongId();

        assertEquals((1_000L << 22) | (5L << 12), first);
        assertEquals((1_000L << 22) | (5L << 12) | 1L, second);
    }

    @Test
    void nextIdMatchesNextLongIdValue() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl a = generator(7, now);
        IdGeneratorImpl b = generator(7, now);

        assertEquals(BigInteger.valueOf(b.nextLongId()), a.nextId());
    }

    @Test
    void differentNodesEmitDisjointIdsAtTheSameMillisecond() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl low = generator(0, now);
        IdGeneratorImpl high = generator(1023, now);

        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 4096; i++) {
            assertTrue(ids.add(low.nextLongId()));
            assertTrue(ids.add(high.nextLongId()));
        }
        assertEquals(8192, ids.size());
        assertTrue(ids.stream().map(id -> low.parseToRecord(id).nodeId()).allMatch(n -> n == 0L || n == 1023L));
    }

    @Test
    void timestampAdvanceResetsSequence() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = generator(1, now);
        generator.nextLongId();
        generator.nextLongId();

        now.incrementAndGet();
        ParsedId parsed = generator.parseToRecord(generator.nextLongId());

        assertEquals(BASE + 1, parsed.timestamp());
        assertEquals(0L, parsed.sequence());
    }

    @Test
    void sequenceRolloverWaitsForNextMillisecond() {
        AtomicLong now = new AtomicLong(BASE);
        AtomicBoolean rolling = new AtomicBoolean();
        AtomicInteger spins = new AtomicInteger();
        // Once rollover starts, the clock stays on the same ms for 3 reads and then ticks forward.
        IdGeneratorImpl generator = new IdGeneratorImpl(9, EPOCH, new TestClock(() -> {
            if (rolling.get() && spins.incrementAndGet() > 3) {
                now.incrementAndGet();
            }
            return now.get();
        }));

        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 4096; i++) {
            assertTrue(ids.add(generator.nextLongId()));
        }
        rolling.set(true);
        long rolled = generator.nextLongId();

        ParsedId parsed = generator.parseToRecord(rolled);
        assertEquals(BASE + 1, parsed.timestamp());
        assertEquals(0L, parsed.sequence());
        assertTrue(ids.add(rolled), "Rollover must not repeat an earlier ID");
        assertTrue(spins.get() > 3, "Generator should have spun waiting for the next millisecond");
    }

    /** Fills one millisecond with all 4,096 sequence values and returns the issued IDs. */
    private static Set<Long> exhaustSequence(IdGeneratorImpl generator) {
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 4096; i++) {
            assertTrue(ids.add(generator.nextLongId()));
        }
        return ids;
    }

    @Test
    void clockStepBackBeyondToleranceDuringRolloverFailsInsteadOfHanging() {
        AtomicLong now = new AtomicLong(BASE);
        AtomicBoolean rolling = new AtomicBoolean();
        IdGeneratorImpl generator = new IdGeneratorImpl(3, EPOCH, new TestClock(() -> {
            long value = now.get();
            if (rolling.get()) {
                now.set(BASE - 100); // clock jumps back 100 ms while waiting for the next ms
            }
            return value;
        }), 5);
        exhaustSequence(generator);
        rolling.set(true);

        // Preemptive timeout: a regression would spin forever, so fail fast instead of hanging CI.
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertThrows(InvalidTimeException.class, generator::nextLongId));
    }

    @Test
    void failedRolloverDoesNotCorruptSequenceState() {
        AtomicLong now = new AtomicLong(BASE);
        Deque<Long> script = new ArrayDeque<>();
        IdGeneratorImpl generator = new IdGeneratorImpl(3, EPOCH, new TestClock(() -> {
            Long scripted = script.poll();
            return scripted != null ? scripted : now.get();
        }), 5);
        Set<Long> issued = exhaustSequence(generator);

        // Call 1: sequence is exhausted at BASE, then the clock steps 100 ms back -> must fail.
        script.addAll(List.of(BASE, BASE - 100));
        assertThrows(InvalidTimeException.class, generator::nextLongId);

        // Call 2: clock is back in the SAME millisecond (sequence still exhausted), then ticks over.
        // A corrupted sequence (wrapped to 0 by the failed call) would re-issue sequence 1 at BASE.
        script.addAll(List.of(BASE, BASE + 1));
        long next = generator.nextLongId();

        assertTrue(issued.add(next), "ID after a failed rollover must not repeat an earlier ID");
        assertEquals(BASE + 1, generator.parseToRecord(next).timestamp());
    }

    @Test
    void clockStepBackWithinToleranceDuringRolloverRecoversWithoutDuplicates() {
        AtomicLong now = new AtomicLong(BASE);
        AtomicBoolean rolling = new AtomicBoolean();
        AtomicInteger reads = new AtomicInteger();
        IdGeneratorImpl generator = new IdGeneratorImpl(3, EPOCH, new TestClock(() -> {
            if (rolling.get()) {
                int n = reads.incrementAndGet();
                if (n == 2) {
                    return BASE - 3; // small NTP step back, within the 5 ms tolerance
                }
                if (n >= 4) {
                    return BASE + 1;
                }
                return BASE;
            }
            return now.get();
        }), 5);
        Set<Long> issued = exhaustSequence(generator);

        rolling.set(true);
        long next = generator.nextLongId();

        assertTrue(issued.add(next));
        assertEquals(BASE + 1, generator.parseToRecord(next).timestamp());
        assertEquals(0L, generator.parseToRecord(next).sequence());
    }

    @Test
    void backwardClockFailsAndDoesNotCorruptState() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = generator(2, now);
        long before = generator.nextLongId();

        now.set(BASE - 10); // beyond the default 5 ms tolerance
        assertThrows(InvalidTimeException.class, generator::nextLongId);

        now.set(BASE + 1);
        assertTrue(generator.nextLongId() > before);
    }

    @Test
    void lockIsReleasedAfterFailure() throws InterruptedException {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = generator(2, now);
        generator.nextLongId();
        now.set(BASE - 10);
        assertThrows(InvalidTimeException.class, generator::nextLongId);
        now.set(BASE + 5);

        // A different thread would block forever if the failed call had not released the lock.
        long[] result = new long[1];
        Thread other = new Thread(() -> result[0] = generator.nextLongId());
        other.start();
        other.join(5_000);

        assertTrue(!other.isAlive() && result[0] > 0);
    }

    @Test
    void generatedIdsAreStrictlyIncreasingAndUnique() {
        IdGeneratorImpl generator = new IdGeneratorImpl(5);
        Set<Long> ids = new HashSet<>();
        long previous = 0;
        for (int i = 0; i < 20_000; i++) {
            long id = generator.nextLongId();
            assertTrue(id > previous, "IDs must be strictly increasing");
            assertTrue(ids.add(id), "Duplicate ID generated");
            previous = id;
        }
    }

    // ---- customEpoch validation --------------------------------------------------------------

    @Test
    void futureEpochIsRejectedAtConstruction() {
        assertThrows(InvalidTimeException.class, () -> new IdGeneratorImpl(123, 23614304021729L));
    }

    @Test
    void epochOneMillisecondAheadOfClockIsRejected() {
        AtomicLong now = new AtomicLong(BASE);
        assertThrows(InvalidTimeException.class,
                () -> new IdGeneratorImpl(1, BASE + 1, new TestClock(now::get)));
    }

    @Test
    void negativeEpochIsRejected() {
        AtomicLong now = new AtomicLong(BASE);
        assertThrows(InvalidTimeException.class,
                () -> new IdGeneratorImpl(1, -1, new TestClock(now::get)));
        assertThrows(InvalidTimeException.class, () -> new IdGeneratorImpl(1, Long.MIN_VALUE));
    }

    @Test
    void epochEqualToCurrentClockIsAccepted() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = new IdGeneratorImpl(1, BASE, new TestClock(now::get));
        long id = generator.nextLongId();
        assertEquals(new ParsedId(BASE, 1, 0), generator.parseToRecord(id));
        assertTrue(id >= 0);
    }

    @Test
    void clockEarlierThanEpochAfterConstructionIsRejected() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = generator(1, now);

        now.set(EPOCH - 1); // timestamp delta -1 would previously slip past the initial lastTimestamp
        assertThrows(InvalidTimeException.class, generator::nextLongId);
        now.set(EPOCH - 500);
        assertThrows(InvalidTimeException.class, generator::nextLongId);
    }

    // ---- 41-bit overflow ---------------------------------------------------------------------

    private static final long MAX_TIMESTAMP = (1L << 41) - 1;

    @Test
    void maximumTimestampIsAcceptedAndOneMoreIsRejected() {
        AtomicLong now = new AtomicLong(MAX_TIMESTAMP);
        IdGeneratorImpl generator = new IdGeneratorImpl(1023, 0, new TestClock(now::get));

        long last = generator.nextLongId();
        assertTrue(last > 0, "Largest timestamp must still give a positive ID");
        assertEquals(new ParsedId(MAX_TIMESTAMP, 1023, 0), generator.parseToRecord(last));

        now.set(MAX_TIMESTAMP + 1);
        assertThrows(InvalidTimeException.class, generator::nextLongId);

        now.set(MAX_TIMESTAMP);
        long again = generator.nextLongId();
        assertEquals(last + 1, again, "A rejected call must not change generator state");
    }

    @Test
    void rolloverIntoOverflowFailsWithoutCorruptingState() {
        AtomicLong now = new AtomicLong(MAX_TIMESTAMP);
        AtomicBoolean rolling = new AtomicBoolean();
        IdGeneratorImpl generator = new IdGeneratorImpl(1, 0, new TestClock(() -> {
            long value = now.get();
            if (rolling.get()) {
                now.set(MAX_TIMESTAMP + 1);
            }
            return value;
        }));
        exhaustSequence(generator);

        rolling.set(true);
        assertThrows(InvalidTimeException.class, generator::nextLongId);
    }

    // ---- NTP tolerance at the start of a call --------------------------------------------------

    @Test
    void backwardStepWithinToleranceWaitsForClockToCatchUp() {
        AtomicLong now = new AtomicLong(BASE);
        Deque<Long> script = new ArrayDeque<>();
        IdGeneratorImpl generator = new IdGeneratorImpl(2, EPOCH, new TestClock(() -> {
            Long scripted = script.poll();
            return scripted != null ? scripted : now.get();
        }), 5);
        long first = generator.nextLongId();

        script.addAll(List.of(BASE - 3, BASE - 1, BASE)); // 3 ms back, then recovers
        long second = generator.nextLongId();

        assertTrue(second > first, "ID after recovery must be greater than the previous one");
        assertEquals(new ParsedId(BASE, 2, 1), generator.parseToRecord(second));
    }

    @Test
    void backwardStepBeyondToleranceFailsImmediately() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = generator(2, now);
        generator.nextLongId();

        now.set(BASE - 6); // default tolerance is 5 ms
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertThrows(InvalidTimeException.class, generator::nextLongId));
    }

    @Test
    void zeroToleranceRejectsAnyBackwardStep() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = new IdGeneratorImpl(2, EPOCH, new TestClock(now::get), 0);
        generator.nextLongId();

        now.set(BASE - 1);
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertThrows(InvalidTimeException.class, generator::nextLongId));
    }

    @Test
    void backwardStepWithinToleranceThatWorsensBeyondToleranceFails() {
        AtomicLong now = new AtomicLong(BASE);
        Deque<Long> script = new ArrayDeque<>();
        IdGeneratorImpl generator = new IdGeneratorImpl(2, EPOCH, new TestClock(() -> {
            Long scripted = script.poll();
            return scripted != null ? scripted : now.get();
        }), 5);
        generator.nextLongId();

        script.addAll(List.of(BASE - 3, BASE - 20)); // starts within tolerance, then steps far back
        assertTimeoutPreemptively(Duration.ofSeconds(10),
                () -> assertThrows(InvalidTimeException.class, generator::nextLongId));
    }

    @Test
    void failedBackwardStepLeavesStateUnchanged() {
        AtomicLong now = new AtomicLong(BASE);
        IdGeneratorImpl generator = generator(2, now);
        long first = generator.nextLongId();

        now.set(BASE - 50);
        assertThrows(InvalidTimeException.class, generator::nextLongId);

        now.set(BASE);
        assertEquals(first + 1, generator.nextLongId());
    }

    // ---- node id derivation -----------------------------------------------------------------

    private static SecureRandom fixedRandom(int... values) {
        return new SecureRandom() {
            private static final long serialVersionUID = 1L;
            private int index;

            @Override
            public int nextInt(int bound) {
                return values[index++ % values.length] % bound;
            }
        };
    }

    @Test
    void emptyHardwareAddressesFallBackToRandomNotZero() {
        long id = IdGeneratorImpl.createNodeId(List::of, fixedRandom(777));
        assertEquals(777L, id);
    }

    @Test
    void nullEmptyAndZeroAddressesAreIgnoredAndFallBackToRandom() {
        long id = IdGeneratorImpl.createNodeId(
                () -> Arrays.asList(null, new byte[0], new byte[6]), fixedRandom(321));
        assertEquals(321L, id);
    }

    @Test
    void failingAddressLookupFallsBackToRandom() {
        long id = IdGeneratorImpl.createNodeId(() -> {
            throw new SocketException("no interfaces");
        }, fixedRandom(55));
        assertEquals(55L, id);
    }

    @Test
    void randomFallbackVariesAcrossConstructions() {
        Set<Long> ids = new HashSet<>();
        SecureRandom real = new SecureRandom();
        for (int i = 0; i < 50; i++) {
            ids.add(IdGeneratorImpl.createNodeId(List::of, real));
        }
        assertTrue(ids.size() > 1, "Empty-MAC fallback must not collapse to a single node id");
        assertTrue(ids.stream().allMatch(v -> v >= 0 && v <= 1023));
    }

    @Test
    void hardwareAddressesGiveDeterministicOrderIndependentNodeId() {
        byte[] a = {1, 2, 3, 4, 5, 6};
        byte[] b = {(byte) 0xAA, (byte) 0xBB, (byte) 0xCC, 1, 2, 3};
        long first = IdGeneratorImpl.createNodeId(() -> List.of(a, b), fixedRandom(1));
        long second = IdGeneratorImpl.createNodeId(() -> List.of(b, a), fixedRandom(2));
        assertEquals(first, second);
        assertTrue(first >= 0 && first <= 1023);
    }

    @Test
    void differentHardwareAddressesSpreadAcrossNodeIds() {
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            byte[] mac = {2, 0, 0, 0, (byte) (i >> 8), (byte) i};
            ids.add(IdGeneratorImpl.createNodeId(() -> List.of(mac), fixedRandom(1)));
        }
        assertTrue(ids.size() > 100, "MAC hash should spread well, got " + ids.size() + " distinct ids");
    }

    @Test
    void realHostHardwareLookupDoesNotFail() throws Exception {
        assertDoesNotThrow(() -> IdGeneratorImpl.readHardwareAddresses());
    }

    // ---- construction -----------------------------------------------------------------------

    @Test
    void nodeLimitExceptionTest() {
        assertThrows(NodeLimitException.class, () -> new IdGeneratorImpl(-1, EPOCH));
        assertThrows(NodeLimitException.class, () -> new IdGeneratorImpl(1024));
        assertThrows(NodeLimitException.class, () -> new IdGeneratorImpl(Long.MIN_VALUE));
        assertThrows(NodeLimitException.class, () -> new IdGeneratorImpl(Long.MAX_VALUE));
    }

    @Test
    void nodeIdBoundsAreAccepted() {
        assertDoesNotThrow(() -> new IdGeneratorImpl(0));
        assertDoesNotThrow(() -> new IdGeneratorImpl(1023));
    }

    @Test
    void negativeToleranceIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> new IdGeneratorImpl(1, EPOCH, Clock.systemUTC(), -1));
    }

    @Test
    void nullClockIsRejected() {
        assertThrows(NullPointerException.class, () -> new IdGeneratorImpl(1, EPOCH, null));
    }

    // ---- accessors and toString -------------------------------------------------------------

    @Test
    void accessorsReturnConfiguredValues() {
        IdGeneratorImpl custom = new IdGeneratorImpl(77, EPOCH + 5, Clock.systemUTC(), 12);
        assertEquals(77L, custom.getNodeId());
        assertEquals(EPOCH + 5, custom.getCustomEpoch());
        assertEquals(12L, custom.getMaxClockBackwardToleranceMillis());
    }

    @Test
    void accessorsReturnDefaults() {
        IdGeneratorImpl explicit = new IdGeneratorImpl(3);
        assertEquals(3L, explicit.getNodeId());
        assertEquals(EPOCH, explicit.getCustomEpoch());
        assertEquals(5L, explicit.getMaxClockBackwardToleranceMillis());

        IdGeneratorImpl fallback = new IdGeneratorImpl();
        assertTrue(fallback.getNodeId() >= 0 && fallback.getNodeId() <= 1023);
        assertEquals(EPOCH, fallback.getCustomEpoch());
    }

    @Test
    void toStringTest() {
        IdGeneratorImpl id = new IdGeneratorImpl(123);
        assertEquals("Snowflake Settings [EPOCH_BITS=41, NODE_ID_BITS=10, SEQUENCE_BITS=12, CUSTOM_EPOCH=1420070400000, NodeId=123]", id.toString());
    }

    @Test
    void implementsIdGeneratorInterface() {
        IdGenerator generator = new IdGeneratorImpl(4);
        assertEquals(4L, generator.getNodeId());
        assertTrue(generator.nextLongId() > 0);
    }

    // ---- parsing ----------------------------------------------------------------------------

    @Test
    void parseTest() {
        Map<String, Long> expected = Map.of(
                "timeStamp", 1420070400000L,
                "sequence", 57L,
                "nodeId", 3L);
        assertEquals(expected, new IdGeneratorImpl(0).parse(12345));
    }

    @Test
    void parseReturnsUnmodifiableMap() {
        Map<String, Long> parsed = new IdGeneratorImpl(0).parse(12345);
        assertThrows(UnsupportedOperationException.class, () -> parsed.put("x", 1L));
    }

    @Test
    void parseRoundTripsGeneratedIdForEveryNodeBoundary() {
        for (long node : new long[] {0, 1, 512, 1023}) {
            AtomicLong now = new AtomicLong(BASE + 123);
            IdGeneratorImpl generator = generator(node, now);
            long id = generator.nextLongId();

            ParsedId parsed = generator.parseToRecord(id);
            assertEquals(new ParsedId(BASE + 123, node, 0), parsed);
            assertEquals(parsed, generator.parseToRecord(BigInteger.valueOf(id)));
            assertEquals(node, generator.parse(id).get("nodeId"));
        }
    }

    @Test
    void parseRoundTripsMaximumSequence() {
        IdGeneratorImpl generator = new IdGeneratorImpl(1023);
        long id = (7L << 22) | (1023L << 12) | 4095L;
        assertEquals(new ParsedId(EPOCH + 7, 1023, 4095), generator.parseToRecord(id));
    }

    @Test
    void parseRejectsNegativeIds() {
        IdGeneratorImpl generator = new IdGeneratorImpl(1);
        assertThrows(IllegalArgumentException.class, () -> generator.parseToRecord(-1L));
        assertThrows(IllegalArgumentException.class, () -> generator.parseToRecord(Long.MIN_VALUE));
        assertThrows(IllegalArgumentException.class, () -> generator.parse(-1L));
    }

    @Test
    void parseRejectsInvalidBigIntegers() {
        IdGeneratorImpl generator = new IdGeneratorImpl(1);
        assertThrows(IllegalArgumentException.class, () -> generator.parseToRecord((BigInteger) null));
        assertThrows(IllegalArgumentException.class, () -> generator.parseToRecord(BigInteger.valueOf(-1)));
        assertThrows(IllegalArgumentException.class,
                () -> generator.parseToRecord(BigInteger.ONE.shiftLeft(63)));
    }
}
