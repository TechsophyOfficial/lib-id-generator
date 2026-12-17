package com.techsophy.idgenerator;

import com.techsophy.idgenerator.exception.InvalidTimeException;
import com.techsophy.idgenerator.exception.NodeLimitException;

import java.math.BigInteger;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Thread-safe Snowflake {@link IdGenerator}.
 *
 * <p>Bit layout of each identifier: {@code 0 | 41-bit timestamp | 10-bit nodeId | 12-bit sequence}.
 * A single instance can issue up to 4,096 identifiers per millisecond. Uniqueness across several
 * JVMs or replicas requires each of them to use a different node id.</p>
 *
 * <p>State is guarded by a {@link ReentrantLock} rather than a {@code synchronized} monitor, so
 * waiting threads never pin a virtual thread's carrier.</p>
 */
public class IdGeneratorImpl implements IdGenerator
{
    private static final int EPOCH_BITS = 41;
    private static final int NODE_ID_BITS = 10;
    private static final int SEQUENCE_BITS = 12;
    private static final long MAX_NODE_ID = (1L << NODE_ID_BITS) - 1;
    private static final long MAX_SEQUENCE = (1L << SEQUENCE_BITS) - 1;
    private static final long MAX_TIMESTAMP = (1L << EPOCH_BITS) - 1;
    private static final long DEFAULT_CUSTOM_EPOCH = 1420070400000L;
    private static final long DEFAULT_MAX_CLOCK_BACKWARD_TOLERANCE_MILLIS = 5L;

    private final long nodeId;
    private final long customEpoch;
    private final long maxClockBackwardToleranceMillis;
    private final Clock clock;
    private final ReentrantLock lock = new ReentrantLock();

    // Both fields are only read or written while holding {@code lock}.
    private long lastTimestamp = -1L;
    private long sequence = 0L;

    /**
     * Creates a generator with a node id derived from this machine's network hardware.
     * Suitable for local use only; in multi-replica deployments use {@link #IdGeneratorImpl(long)}
     * with a unique node id per replica.
     */
    public IdGeneratorImpl()
    {
        this(createNodeId(IdGeneratorImpl::readHardwareAddresses, new SecureRandom()), DEFAULT_CUSTOM_EPOCH);
    }

    /**
     * Creates a generator with an explicit node id and the default epoch (2015-01-01T00:00:00Z).
     *
     * @param nodeId unique node id, {@code 0..1023}
     * @throws NodeLimitException if {@code nodeId} is out of range
     */
    public IdGeneratorImpl(long nodeId)
    {
        this(nodeId, DEFAULT_CUSTOM_EPOCH);
    }

    /**
     * Creates a generator with an explicit node id and custom epoch.
     *
     * @param nodeId      unique node id, {@code 0..1023}
     * @param customEpoch epoch, in epoch milliseconds, that the timestamp field counts from
     * @throws NodeLimitException   if {@code nodeId} is out of range
     * @throws InvalidTimeException if {@code customEpoch} is negative or in the future
     */
    public IdGeneratorImpl(long nodeId, long customEpoch)
    {
        this(nodeId, customEpoch, Clock.systemUTC());
    }

    /**
     * Creates a generator that reads time from the given clock.
     *
     * @param nodeId      unique node id, {@code 0..1023}
     * @param customEpoch epoch, in epoch milliseconds, that the timestamp field counts from
     * @param clock       time source; inject a controllable clock in tests
     * @throws NodeLimitException   if {@code nodeId} is out of range
     * @throws NullPointerException if {@code clock} is {@code null}
     * @throws InvalidTimeException if {@code customEpoch} is negative or in the future
     */
    public IdGeneratorImpl(long nodeId, long customEpoch, Clock clock)
    {
        this(nodeId, customEpoch, clock, DEFAULT_MAX_CLOCK_BACKWARD_TOLERANCE_MILLIS);
    }

    /**
     * Creates a fully configured generator.
     *
     * @param nodeId                          unique node id, {@code 0..1023}
     * @param customEpoch                     epoch, in epoch milliseconds, that the timestamp
     *                                        field counts from
     * @param clock                           time source
     * @param maxClockBackwardToleranceMillis how far, in milliseconds, the clock may step backwards
     *                                        (for example an NTP correction) before generation
     *                                        fails. A smaller step makes the generator wait until
     *                                        the clock catches up; a larger one throws
     *                                        {@link InvalidTimeException}
     * @throws NodeLimitException       if {@code nodeId} is out of range
     * @throws NullPointerException     if {@code clock} is {@code null}
     * @throws IllegalArgumentException if {@code maxClockBackwardToleranceMillis} is negative
     * @throws InvalidTimeException     if {@code customEpoch} is negative or later than the
     *                                  clock's current time
     */
    public IdGeneratorImpl(long nodeId, long customEpoch, Clock clock, long maxClockBackwardToleranceMillis)
    {
        if (nodeId < 0 || nodeId > MAX_NODE_ID)
        {
            throw new NodeLimitException(String.format("NodeId must be between %d and %d", 0, MAX_NODE_ID));
        }
        if (maxClockBackwardToleranceMillis < 0)
        {
            throw new IllegalArgumentException("maxClockBackwardToleranceMillis must not be negative");
        }
        Objects.requireNonNull(clock, "clock");
        if (customEpoch < 0 || customEpoch > clock.millis())
        {
            throw new InvalidTimeException("customEpoch must be between 0 and the current time");
        }
        this.nodeId = nodeId;
        this.customEpoch = customEpoch;
        this.clock = clock;
        this.maxClockBackwardToleranceMillis = maxClockBackwardToleranceMillis;
    }

    @Override
    public long nextLongId()
    {
        lock.lock();
        try
        {
            long currentTimestamp = timestamp();
            if (currentTimestamp < 0)
            {
                throw new InvalidTimeException("Invalid System Clock!");
            }
            if (currentTimestamp < lastTimestamp)
            {
                // Small backward step (e.g. NTP): wait for the clock to catch up; large: fail.
                currentTimestamp = awaitTimestamp(currentTimestamp, lastTimestamp);
            }
            long nextSequence = 0;
            if (currentTimestamp == lastTimestamp)
            {
                nextSequence = (sequence + 1) & MAX_SEQUENCE;
                if (nextSequence == 0)
                {
                    // Sequence exhausted: wait for the next millisecond.
                    currentTimestamp = awaitTimestamp(currentTimestamp, lastTimestamp + 1);
                }
            }
            if (currentTimestamp > MAX_TIMESTAMP)
            {
                throw new InvalidTimeException("Timestamp exceeds the 41-bit range; customEpoch is too old");
            }

            // Nothing above mutated state, so every failure leaves the generator unchanged.
            sequence = nextSequence;
            lastTimestamp = currentTimestamp;
            return currentTimestamp << (NODE_ID_BITS + SEQUENCE_BITS)
                    | (nodeId << SEQUENCE_BITS)
                    | sequence;
        }
        finally
        {
            lock.unlock();
        }
    }

    @Override
    public BigInteger nextId()
    {
        return BigInteger.valueOf(nextLongId());
    }

    private long timestamp()
    {
        return clock.millis() - customEpoch;
    }

    /**
     * Spins until the clock reaches {@code target}. Throws if, at any point, the clock is more than
     * {@code maxClockBackwardToleranceMillis} behind the last issued timestamp.
     */
    private long awaitTimestamp(long currentTimestamp, long target)
    {
        long timestamp = currentTimestamp;
        while (timestamp < target)
        {
            if (lastTimestamp - timestamp > maxClockBackwardToleranceMillis)
            {
                throw new InvalidTimeException("Invalid System Clock!");
            }
            Thread.onSpinWait();
            timestamp = timestamp();
        }
        return timestamp;
    }

    /** Source of hardware (MAC) addresses; entries may be {@code null} or empty. */
    @FunctionalInterface
    interface HardwareAddressSource
    {
        Collection<byte[]> read() throws Exception;
    }

    static Collection<byte[]> readHardwareAddresses() throws SocketException
    {
        List<byte[]> addresses = new ArrayList<>();
        // getNetworkInterfaces() may return null when the host has no interfaces.
        Enumeration<NetworkInterface> found = NetworkInterface.getNetworkInterfaces();
        List<NetworkInterface> interfaces = Optional.ofNullable(found)
                .<List<NetworkInterface>>map(Collections::list)
                .orElseGet(Collections::emptyList);
        for (NetworkInterface networkInterface : interfaces)
        {
            addresses.add(networkInterface.getHardwareAddress());
        }
        return addresses;
    }

    /**
     * Derives a node id from the hardware addresses of this machine. When no usable address exists
     * (typical in containers) or the lookup fails, a random node id is used instead of a constant,
     * so replicas do not all collapse onto the same id.
     */
    static long createNodeId(HardwareAddressSource source, SecureRandom random)
    {
        List<byte[]> macs = new ArrayList<>();
        try
        {
            for (byte[] mac : source.read())
            {
                if (mac != null && mac.length > 0 && !isAllZero(mac))
                {
                    macs.add(mac);
                }
            }
        }
        catch (Exception ex)
        {
            macs.clear();
        }
        if (macs.isEmpty())
        {
            return random.nextInt((int) MAX_NODE_ID + 1);
        }
        // Sort so the result does not depend on interface enumeration order.
        macs.sort(Arrays::compareUnsigned);
        try
        {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (byte[] mac : macs)
            {
                digest.update(mac);
            }
            return ByteBuffer.wrap(digest.digest()).getLong() & MAX_NODE_ID;
        }
        catch (NoSuchAlgorithmException ex)
        {
            // SHA-256 is mandatory in every JDK; fall back rather than fail construction.
            return random.nextInt((int) MAX_NODE_ID + 1);
        }
    }

    private static boolean isAllZero(byte[] bytes)
    {
        for (byte b : bytes)
        {
            if (b != 0)
            {
                return false;
            }
        }
        return true;
    }

    @Override
    public ParsedId parseToRecord(long id)
    {
        if (id < 0)
        {
            throw new IllegalArgumentException("id must not be negative");
        }
        long timestamp = (id >>> (NODE_ID_BITS + SEQUENCE_BITS)) + customEpoch;
        long node = (id >>> SEQUENCE_BITS) & MAX_NODE_ID;
        long seq = id & MAX_SEQUENCE;
        return new ParsedId(timestamp, node, seq);
    }

    @Override
    public ParsedId parseToRecord(BigInteger id)
    {
        if (id == null || id.signum() < 0 || id.bitLength() > 63)
        {
            throw new IllegalArgumentException("id must be a non-null, non-negative 63-bit value");
        }
        return parseToRecord(id.longValue());
    }

    @Override
    public Map<String, Long> parse(long id)
    {
        ParsedId parsed = parseToRecord(id);
        return Map.of(
                "timeStamp", parsed.timestamp(),
                "nodeId", parsed.nodeId(),
                "sequence", parsed.sequence());
    }

    @Override
    public long getNodeId()
    {
        return nodeId;
    }

    @Override
    public long getCustomEpoch()
    {
        return customEpoch;
    }

    /**
     * Returns how far, in milliseconds, the clock may step backwards before generation fails.
     *
     * @return the configured tolerance, {@code 0} or greater
     */
    public long getMaxClockBackwardToleranceMillis()
    {
        return maxClockBackwardToleranceMillis;
    }

    @Override
    public String toString()
    {
        return "Snowflake Settings [EPOCH_BITS=" + EPOCH_BITS + ", NODE_ID_BITS=" + NODE_ID_BITS
                + ", SEQUENCE_BITS=" + SEQUENCE_BITS + ", CUSTOM_EPOCH=" + customEpoch
                + ", NodeId=" + nodeId + "]";
    }
}
