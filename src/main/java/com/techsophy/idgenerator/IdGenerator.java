package com.techsophy.idgenerator;

import java.math.BigInteger;
import java.util.Map;

/**
 * Generates and inspects unique, time-ordered 64-bit Snowflake identifiers.
 *
 * <p>Every identifier is a non-negative signed {@code long} with this layout
 * (most significant bit first):</p>
 *
 * <pre>
 * | 1 bit sign (0) | 41 bits timestamp delta (ms) | 10 bits nodeId | 12 bits sequence |
 * </pre>
 *
 * <p>Implementations must be safe for concurrent use. Identifiers are unique only among
 * generators that use distinct node ids; they are <strong>not</strong> secrets, because the
 * creation time, node id and sequence can be read back from any identifier.</p>
 */
public interface IdGenerator
{
    /**
     * Returns the next identifier as a primitive {@code long} (no allocation).
     *
     * @return a non-negative identifier, greater than every identifier previously returned by
     *         this generator
     * @throws com.techsophy.idgenerator.exception.InvalidTimeException if the clock moved backwards
     *         by more than the configured tolerance, is earlier than the custom epoch, or the
     *         41-bit timestamp range is exhausted
     */
    long nextLongId();

    /**
     * Returns the next identifier as a {@link BigInteger}. The numeric value is identical to
     * {@link #nextLongId()}; this method exists for source compatibility with earlier versions.
     *
     * @return the next identifier
     * @throws com.techsophy.idgenerator.exception.InvalidTimeException if the system clock
     *         moved backwards
     */
    BigInteger nextId();

    /**
     * Splits an identifier into its timestamp, node id and sequence.
     *
     * @param id an identifier produced by a generator using the same custom epoch
     * @return the decoded components
     * @throws IllegalArgumentException if {@code id} is negative
     */
    ParsedId parseToRecord(long id);

    /**
     * Splits an identifier into its timestamp, node id and sequence.
     *
     * @param id an identifier produced by a generator using the same custom epoch
     * @return the decoded components
     * @throws IllegalArgumentException if {@code id} is {@code null}, negative, or does not fit
     *         in 63 bits
     */
    ParsedId parseToRecord(BigInteger id);

    /**
     * Splits an identifier into an unmodifiable map with the keys {@code "timeStamp"} (absolute
     * epoch milliseconds), {@code "nodeId"} and {@code "sequence"}.
     *
     * @param id an identifier produced by a generator using the same custom epoch
     * @return the decoded components
     * @throws IllegalArgumentException if {@code id} is negative
     */
    Map<String, Long> parse(long id);

    /**
     * Returns the node id embedded in every identifier this generator creates.
     *
     * @return a value between {@code 0} and {@code 1023}
     */
    long getNodeId();

    /**
     * Returns the custom epoch, in milliseconds since {@code 1970-01-01T00:00:00Z}, that the
     * timestamp field is measured from.
     *
     * @return the custom epoch in epoch milliseconds
     */
    long getCustomEpoch();
}
