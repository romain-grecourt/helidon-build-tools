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

import java.io.OutputStream;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Formatter;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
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

    private static ConsoleRecorder console(boolean ansi) {
        return ConsoleRecorder.create(Console.builder()
                .output(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain())).build());
    }
}
