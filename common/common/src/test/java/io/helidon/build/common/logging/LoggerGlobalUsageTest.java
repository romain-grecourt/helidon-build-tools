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

import java.io.OutputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.common.console.ConsoleRecorder;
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
    void consoleBindingsSelectDefaultDestinationsWithoutChangingTheSharedLevel() {
        Level saved = LOGGER.level();
        ConsoleRecorder first = console(false);
        ConsoleRecorder second = console(true);
        try {
            LOGGER.level(Level.DEBUG);
            try (Console.Binding outer = Console.bind(first);
                 Logger.Binding firstLog = Logger.bind(Logger.create(first.out().printStream(), first.err().printStream(),
                                                                    Level.DEBUG))) {
                LOGGER.debug("first");
                try (Console.Binding inner = Console.bind(second);
                     Logger.Binding secondLog = Logger.bind(Logger.create(second.out().printStream(), second.err().printStream(),
                                                                          Level.DEBUG, Logger.Formatter.ansi()))) {
                    assertSame(LOGGER, Logger.global());
                    assertEquals(Level.DEBUG, LOGGER.level());
                    LOGGER.info("$(red second)");
                }
                LOGGER.warn("restored");
            }
            assertEquals("first" + System.lineSeparator(), first.stdOut());
            assertEquals("WARNING: restored" + System.lineSeparator(), first.stdErr());
            assertEquals("\033[31msecond\033[m" + System.lineSeparator(), second.stdOut());
        } finally {
            LOGGER.level(saved);
        }
    }

    @Test
    void loggerAndCombinedBindingsRetainBackendRoutingFormattingAndThreshold() {
        ConsoleRecorder backend = console(false);
        ConsoleRecorder channels = console(true);
        Logger logger = Logger.create(backend.out().printStream(), backend.err().printStream(), Level.WARN);
        try (Logger.Binding logging = Logger.bind(logger)) {
            LOGGER.info("hidden");
            LOGGER.warn("$(red logger only)");
            try (Console.Binding io = Console.bind(channels)) {
                Console.global().out().renderLine("$(blue channel)");
                LOGGER.error("$(blue diagnostic)");
                assertEquals(Level.WARN, LOGGER.level());
                assertSame(logger, Logger.current());
            }
        }
        assertEquals("WARNING: logger only" + System.lineSeparator()
                + "ERROR: diagnostic" + System.lineSeparator(), backend.stdErr());
        assertEquals("\033[34mchannel\033[m" + System.lineSeparator(), channels.output());
    }

    @Test
    void nestedGlobalBindingResolvesBackendAndFailureRestoresSelection() {
        Logger original = Logger.current();
        Logger first = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG);
        Logger second = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.ERROR);
        try (Logger.Binding outer = Logger.bind(first)) {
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
    void resolvedDefaultSharesLevelButRemainsIndependentOfConsoleBindings() throws Exception {
        Logger backend = Logger.current();
        Level saved = backend.level();
        ConsoleRecorder source = console(false);
        ConsoleRecorder receiving = console(false);
        try {
            backend.level(Level.ERROR);
            try (Console.Binding channels = Console.bind(source)) {
                CompletableFuture.runAsync(() -> {
                    Logger previous = Logger.current();
                    try (Console.Binding io = Console.bind(receiving);
                         Logger.Binding logging = Logger.bind(backend)) {
                        LOGGER.level(Level.DEBUG);
                        LOGGER.debug("worker");
                    }
                    assertSame(previous, Logger.current());
                }).get(10, TimeUnit.SECONDS);
            }
            assertEquals(Level.DEBUG, backend.level());
            assertEquals("", source.output());
            assertEquals("", receiving.output());
        } finally {
            backend.level(saved);
        }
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

    private static ConsoleRecorder console(boolean ansi) {
        return ConsoleRecorder.create(Console.builder()
                .output(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain())).build());
    }
}
