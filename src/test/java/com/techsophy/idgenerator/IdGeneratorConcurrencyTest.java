package com.techsophy.idgenerator;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdGeneratorConcurrencyTest {

    private static final int TASKS = 64;
    private static final int IDS_PER_TASK = 2_000;

    @Test
    void platformThreadsProduceUniquePositiveMonotonicIds() throws Exception {
        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            runStress(pool);
        }
    }

    @Test
    void virtualThreadsProduceUniquePositiveMonotonicIds() throws Exception {
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            runStress(pool);
        }
    }

    private static void runStress(ExecutorService pool) throws Exception {
        IdGenerator generator = new IdGeneratorImpl(11);
        Set<Long> seen = ConcurrentHashMap.newKeySet();
        List<Callable<Boolean>> tasks = new ArrayList<>();
        for (int t = 0; t < TASKS; t++) {
            tasks.add(() -> {
                long previous = 0;
                for (int i = 0; i < IDS_PER_TASK; i++) {
                    long id = generator.nextLongId();
                    if (id <= 0 || id <= previous || !seen.add(id)) {
                        return false;
                    }
                    previous = id;
                }
                return true;
            });
        }
        for (Future<Boolean> result : pool.invokeAll(tasks)) {
            assertTrue(result.get(), "Non-positive, non-monotonic or duplicate ID observed");
        }
        assertEquals(TASKS * IDS_PER_TASK, seen.size());
    }
}
