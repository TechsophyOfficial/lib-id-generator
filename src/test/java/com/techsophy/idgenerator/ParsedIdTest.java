package com.techsophy.idgenerator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ParsedIdTest {

    @Test
    void holdsComponents() {
        ParsedId id = new ParsedId(10L, 2L, 3L);
        assertEquals(10L, id.timestamp());
        assertEquals(2L, id.nodeId());
        assertEquals(3L, id.sequence());
        assertEquals(new ParsedId(10L, 2L, 3L), id);
    }

    @Test
    void acceptsZeros() {
        new ParsedId(0, 0, 0);
    }

    @Test
    void rejectsNegativeComponents() {
        assertThrows(IllegalArgumentException.class, () -> new ParsedId(-1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ParsedId(0, -1, 0));
        assertThrows(IllegalArgumentException.class, () -> new ParsedId(0, 0, -1));
    }
}
