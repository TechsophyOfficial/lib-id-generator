package com.techsophy.idgenerator;

/**
 * The decoded components of a Snowflake identifier.
 *
 * @param timestamp creation time in absolute epoch milliseconds (custom epoch already added back)
 * @param nodeId    the node id of the generator that created the identifier ({@code 0..1023})
 * @param sequence  the per-millisecond sequence number ({@code 0..4095})
 */
public record ParsedId(long timestamp, long nodeId, long sequence)
{
    /**
     * Creates a parsed identifier.
     *
     * @throws IllegalArgumentException if any component is negative
     */
    public ParsedId
    {
        if (timestamp < 0 || nodeId < 0 || sequence < 0)
        {
            throw new IllegalArgumentException("ParsedId components must not be negative");
        }
    }
}
