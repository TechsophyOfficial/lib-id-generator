package com.techsophy.idgenerator.exception;

/**
 * Thrown when the system clock or the configured epoch makes it unsafe to generate an identifier,
 * for example when the clock moved backwards.
 */
public class InvalidTimeException extends RuntimeException
{
    private static final long serialVersionUID = 1L;

    /**
     * Creates the exception with a message.
     *
     * @param message description of the clock problem
     */
    public InvalidTimeException(String message)
    {
        super(message);
    }

    /**
     * Creates the exception with a message and a cause.
     *
     * @param message description of the clock problem
     * @param cause   the underlying cause
     */
    public InvalidTimeException(String message, Throwable cause)
    {
        super(message, cause);
    }
}
