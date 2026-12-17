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
package io.helidon.build.common.console;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Formatter;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConsoleLoggerTest {
    private static final Logger LOGGER = Logger.global();

    @Test
    void factoriesCaptureOutputsAnsiAndInitialLevelWithIndependentThresholds() {
        ConsoleRecorder first = console(true);
        ConsoleRecorder second = console(false);
        Logger backend = Logger.create(second.out().printStream(), second.err().printStream(), Level.VERBOSE);
        Logger captured;
        try (Console.Binding io = Console.bind(first)) {
            captured = Logger.callWith(backend,
                    () -> Logger.create(first.out().printStream(), first.err().printStream(), LOGGER.level(),
                                        Formatter.ansi()));
        }
        backend.level(Level.ERROR);
        try (Console.Binding io = Console.bind(second)) {
            assertEquals(Level.VERBOSE, captured.level());
            captured.info("$(red fixed)");
        }
        assertEquals("\033[31mfixed\033[m" + System.lineSeparator(), first.output());
        assertEquals("", second.output());
        Logger independent = Logger.create(first.out().printStream(), first.err().printStream(), Level.INFO, Formatter.ansi());
        captured.level(Level.DEBUG);
        assertNotSame(captured, independent);
        assertEquals(Level.INFO, independent.level());
        assertThrows(NullPointerException.class, () -> captured.level(null));
    }

    @Test
    void adapterKeepsTheExplicitBackendAndItsMutableThreshold() throws Exception {
        ConsoleRecorder first = console(false);
        ConsoleRecorder second = console(true);
        Logger backend = Logger.create(first.out().printStream(), first.err().printStream(), Level.WARN);
        try (Console.Binding io = Console.bind(second);
             Logger.Binding logging = Logger.bind(
                     Logger.create(second.out().printStream(), second.err().printStream(), Level.DEBUG));
             OutputStream adapter = OutputStreams.lines((line, terminator) -> backend.info("%s", line))) {
            ConsoleOutput output = ConsoleOutput.create(adapter);
            output.println("hidden");
            backend.level(Level.INFO);
            output.println("$(blue literal) 100%");
        }
        assertEquals("literal 100%" + System.lineSeparator(), first.output());
        assertEquals("", second.output());
    }

    @Test
    void processLoggerDoesNotWriteIntoAConsoleBoundToItsLineAdapter() throws Exception {
        Level saved = LOGGER.level();
        try (OutputStream adapter = OutputStreams.lines((line, terminator) -> LOGGER.info("%s", line))) {
            LOGGER.level(Level.INFO);
            Console console = Console.builder().output(adapter).build();
            try (Console.Binding io = Console.bind(console)) {
                Console.global().out().println("no cycle");
            }
        } finally {
            LOGGER.level(saved);
        }
    }

    @Test
    void scopedLoggerEmitsEachVisibleEntryToTheRecordingConsoleOnce() {
        ConsoleRecorder console = console(false);
        Logger backend = Logger.create(console.out().printStream(), console.err().printStream(), Level.WARN);
        try (Console.Binding io = Console.bind(console);
             Logger.Binding logging = Logger.bind(backend)) {
            Console.global().out().println("channel");
            LOGGER.info("hidden");
            LOGGER.warn("visible");
        }
        assertEquals("channel" + System.lineSeparator() + "WARNING: visible" + System.lineSeparator(),
                console.output());
    }

    @Test
    void loggingProducersConvertDestinationFailuresToCheckedIOException() throws Exception {
        IOException broken = new IOException("logging destination failed");
        Console destination = Console.builder().output(new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw broken;
            }
        }).build();
        Logger direct = Logger.create(destination.out().printStream(), destination.err().printStream(), Level.INFO);
        try (OutputStream adapter = OutputStreams.lines((line, terminator) -> direct.info("%s", line))) {
            ConsoleOutput output = ConsoleOutput.create(adapter);
            assertSame(broken, assertThrows(UncheckedIOException.class, () -> output.println("ordinary")).getCause());
        }
        Logger borrowed = Logger.create(destination.out().printStream(), destination.err().printStream(), Level.INFO);
        try (OutputStream adapter = OutputStreams.lines((line, terminator) -> borrowed.info("%s", line));
             OutputStream producer = ConsoleOutput.create(adapter).outputStream()) {
            assertSame(broken, assertThrows(IOException.class, () -> producer.write("producer\n".getBytes(UTF_8))));
        }
    }

    @Test
    void loggerFormatsRichTextExactlyOnce() {
        ConsoleRecorder console = ConsoleRecorder.create(Console.quiet());
        Logger.create(console.out().printStream(), console.err().printStream(), Level.INFO)
                .info("$(red %s) 100%%", "%s");
        assertEquals("%s 100%" + System.lineSeparator(), console.output());
    }

    @Test
    void loggerAdapterUsesLiteralContentAndOneLoggerTerminator() throws Exception {
        ConsoleRecorder recorded = ConsoleRecorder.create(Console.quiet());
        Logger logger = Logger.create(recorded.out().printStream(), recorded.err().printStream(), Level.INFO);
        try (OutputStream stream = OutputStreams.lines((line, terminator) -> logger.info("%s", line))) {
            stream.write("100% %s é\r".getBytes(UTF_8));
            stream.flush();
            stream.write("\n\nlast".getBytes(UTF_8));
        }
        String eol = System.lineSeparator();
        assertEquals("100% %s é" + eol + eol + "last" + eol, recorded.output());
    }

    @Test
    void passiveRecordingIsNonDrainingAndIncludesOnlyEmittedLogs() throws Exception {
        ConsoleRecorder recorded = ConsoleRecorder.create(Console.quiet());
        recorded.out().render("$(red output)");
        recorded.err().print("error");
        Logger.create(recorded.out().printStream(), recorded.err().printStream(), Level.WARN).info("hidden");
        Logger.create(recorded.out().printStream(), recorded.err().printStream(), Level.INFO)
                .warn("visible");
        assertEquals("output", recorded.stdOut());
        assertEquals("errorWARNING: visible" + System.lineSeparator(), recorded.stdErr());
        String combined = "outputerrorWARNING: visible" + System.lineSeparator();
        assertEquals(combined, recorded.output());
        assertEquals(combined, recorded.output());
    }

    @Test
    void nestedConsoleAndLoggerBindingsRestoreTheOuterDestinations() {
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

    private static ConsoleRecorder console(boolean ansi) {
        return ConsoleRecorder.create(Console.builder()
                .output(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain())).build());
    }
}
