package com.techsophy.idgenerator.exception;

/**
 * Thrown when a node id is outside the supported range {@code 0..1023}.
 */
public class NodeLimitException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message description of the invalid node id
     */
    public NodeLimitException(String message)
    {
        super(message);
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message description of the invalid node id
     * @param cause   the underlying cause
     */
    public NodeLimitException(String message, Throwable cause)
    {
        super(message, cause);
    }
}
