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
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConsoleLoggerTest {
    @Test
    void factoriesCaptureOutputsAnsiAndInitialLevelWithIndependentThresholds() {
        Console first = console(true);
        Console second = console(false);
        Logger backend = Logger.create(second.out().printStream(), second.err().printStream(), Level.VERBOSE, second.ansi());
        Logger captured;
        try (Console.Binding io = Console.bind(first);
             Logger.Binding logging = Logger.bind(backend)) {
            captured = Logger.create(first.out().printStream(), first.err().printStream(), Logger.global().level(), first.ansi());
        }
        backend.level(Level.ERROR);
        try (Console.Binding io = Console.bind(second)) {
            assertEquals(Level.VERBOSE, captured.level());
            captured.info("$(red fixed)");
        }
        assertEquals("\033[31mfixed\033[m" + System.lineSeparator(), first.recorder().output());
        assertEquals("", second.recorder().output());
        Logger independent = Logger.create(first.out().printStream(), first.err().printStream(), Level.INFO, first.out().ansi());
        captured.level(Level.DEBUG);
        assertNotSame(captured, independent);
        assertEquals(Level.INFO, independent.level());
        assertThrows(NullPointerException.class, () -> captured.level(null));
    }

    @Test
    void adapterKeepsTheExplicitBackendAndItsMutableThreshold() throws Exception {
        Console first = console(false);
        Console second = console(true);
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
        assertEquals("literal 100%" + System.lineSeparator(), first.recorder().output());
        assertEquals("", second.recorder().output());
    }

    @Test
    void processLoggerDoesNotWriteIntoAConsoleBoundToItsLineAdapter() throws Exception {
        Level saved = Logger.global().level();
        try (OutputStream adapter = OutputStreams.lines((line, terminator) -> Logger.global().info("%s", line));
             Logger.Recorder lines = Logger.recorder(Level.INFO).start()) {
            Logger.global().level(Level.INFO);
            Console console = Console.builder().output(adapter).build();
            try (Console.Binding io = Console.bind(console)) {
                Console.global().out().println("no cycle");
            }
            assertEquals("no cycle" + System.lineSeparator(), lines.output());
        } finally {
            Logger.global().level(saved);
        }
    }

    @Test
    void loggerRecorderAndConsoleRecorderCaptureTheirOwnTrafficExactlyOnce() {
        Console console = console(false);
        Logger backend = Logger.create(console.out().printStream(), console.err().printStream(), Level.WARN, console.ansi());
        try (Console.Binding io = Console.bind(console);
             Logger.Binding logging = Logger.bind(backend);
             Logger.Recorder recorder = Logger.recorder(Level.DEBUG).start()) {
            Console.global().out().println("channel");
            Logger.global().info("hidden");
            Logger.global().warn("visible");
            assertEquals("hidden" + System.lineSeparator() + "WARNING: visible" + System.lineSeparator(), recorder.output());
        }
        assertEquals("channel" + System.lineSeparator() + "WARNING: visible" + System.lineSeparator(),
                console.recorder().output());
    }

    private static Console console(boolean ansi) {
        return Console.builder().ansi(ansi).recorder(ConsoleRecorder.create()).build();
    }
}
