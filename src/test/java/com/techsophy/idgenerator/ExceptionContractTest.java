package com.techsophy.idgenerator;

import com.techsophy.idgenerator.exception.InvalidTimeException;
import com.techsophy.idgenerator.exception.NodeLimitException;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class ExceptionContractTest {

    private final Throwable cause = new IllegalStateException("root");

    @Test
    void invalidTimeExceptionKeepsMessageAndCause() {
        assertEquals("m", new InvalidTimeException("m").getMessage());
        InvalidTimeException e = new InvalidTimeException("m", cause);
        assertEquals("m", e.getMessage());
        assertSame(cause, e.getCause());
    }

    @Test
    void nodeLimitExceptionKeepsMessageAndCause() {
        assertEquals("m", new NodeLimitException("m").getMessage());
        NodeLimitException e = new NodeLimitException("m", cause);
        assertEquals("m", e.getMessage());
        assertSame(cause, e.getCause());
    }

    @Test
    void exceptionsSurviveSerialization() throws IOException, ClassNotFoundException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ObjectOutputStream out = new ObjectOutputStream(bytes)) {
            out.writeObject(new NodeLimitException("limit"));
        }
        try (ObjectInputStream in = new ObjectInputStream(new ByteArrayInputStream(bytes.toByteArray()))) {
            assertEquals("limit", ((NodeLimitException) in.readObject()).getMessage());
        }
    }
}
