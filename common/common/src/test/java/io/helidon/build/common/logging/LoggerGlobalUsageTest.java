/*
 * Copyright (c) 2026 Oracle and/or its affiliates.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.helidon.build.common.logging;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoggerGlobalUsageTest {
    private static final Logger LOGGER = Logger.global();

    @Test
    void nestedGlobalBindingResolvesBackendAndFailureRestoresSelection() {
        Logger original = Logger.current();
        Logger first = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG);
        Logger second = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.ERROR);
        try (Logger.Binding outer = Logger.bind(first)) {
            assertSame(first, Logger.detach(LOGGER));
            assertSame(second, Logger.detach(second));
            assertThrows(IllegalArgumentException.class, () -> {
                try (Logger.Binding captured = Logger.bind(LOGGER)) {
                    assertSame(first, Logger.current());
                    try (Logger.Binding inner = Logger.bind(second)) {
                        assertSame(second, Logger.current());
                        assertSame(LOGGER, LOGGER.level(Level.WARN));
                        assertEquals(Level.WARN, second.level());
                    }
                    assertSame(first, Logger.current());
                    throw new IllegalArgumentException("failure");
                }
            });
            assertSame(first, Logger.current());
            assertEquals(Level.DEBUG, LOGGER.level());
        }
        assertSame(original, Logger.current());
        assertThrows(NullPointerException.class, () -> Logger.detach(null));
        assertThrows(NullPointerException.class, () -> Logger.bind(null));
    }

    @Test
    void bindingsRequireTheirOwningThreadAndReverseClosureOrder() throws Exception {
        Logger original = Logger.current();
        Logger.Binding outer = Logger.bind(Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.INFO));
        Logger.Binding inner = Logger.bind(Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.ERROR));
        try {
            assertThrows(IllegalStateException.class, outer::close);
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class, inner::close))
                    .get(10, TimeUnit.SECONDS);
            assertEquals(Level.ERROR, LOGGER.level());
        } finally {
            inner.close();
            outer.close();
        }
        assertThrows(IllegalStateException.class, outer::close);
        assertSame(original, Logger.current());
    }

    @Test
    void explicitBackendRequiresAHandoffAndDoesNotLeakIntoTheReceivingThread() throws Exception {
        Logger backend = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG);
        try (Logger.Binding logging = Logger.bind(backend)) {
            Logger handoff = Logger.current();
            CompletableFuture.runAsync(() -> {
                Logger previous = Logger.current();
                assertNotSame(backend, previous);
                try (Logger.Binding scope = Logger.bind(handoff)) {
                    assertSame(backend, Logger.current());
                    assertTrue(LOGGER.isEnabled(Level.DEBUG));
                }
                assertSame(previous, Logger.current());
            }).get(10, TimeUnit.SECONDS);
            assertSame(backend, Logger.current());
        }
    }
}
