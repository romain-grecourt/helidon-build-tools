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

import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConsoleLoggerTest {
    @Test
    void factoriesCaptureOutputsAnsiAndInitialLevelWithIndependentThresholds() {
        Console first = console(true);
        Console second = console(false);
        Logger backend = Logger.create(second, Level.VERBOSE);
        Logger captured;
        try (Console.Binding io = Console.bind(first);
             Logger.Binding logging = Logger.bind(backend)) {
            captured = Logger.create();
        }
        backend.level(Level.ERROR);
        try (Console.Binding io = Console.bind(second)) {
            assertEquals(Level.VERBOSE, captured.level());
            captured.info("$(red fixed)");
        }
        assertEquals("\033[31mfixed\033[m" + System.lineSeparator(), first.recorder().output());
        assertEquals("", second.recorder().output());
        Logger independent = Logger.create(first.out(), first.err(), Level.INFO);
        captured.level(Level.DEBUG);
        assertNotSame(captured, independent);
        assertEquals(Level.INFO, independent.level());
        assertThrows(NullPointerException.class, () -> captured.level(null));
    }

    @Test
    void adapterCapturesTheExplicitBackendAndKeepsItsMutableThreshold() throws Exception {
        Console first = console(false);
        Console second = console(true);
        Logger backend = Logger.create(first, Level.WARN);
        ConsoleOutput adapter;
        try (Logger.Binding logging = Logger.bind(backend)) {
            adapter = ConsoleOutput.logging(Logger.global(), Level.INFO);
            assertSame(backend, Logger.capture(Logger.global()));
        }
        try (Console.Binding io = Console.bind(second);
             Logger.Binding logging = Logger.bind(Logger.create(second, Level.DEBUG));
             OutputStream producer = adapter.outputStream()) {
            adapter.println("hidden");
            backend.level(Level.INFO);
            producer.write("$(blue literal) 100%\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        assertEquals("literal 100%" + System.lineSeparator(), first.recorder().output());
        assertEquals("", second.recorder().output());
    }

    @Test
    void defaultAdapterCapturesFixedOutputsAndLevelBeforeConsoleRebinding() {
        Console first = console(false);
        Level saved = Logger.global().level();
        ConsoleOutput adapter;
        try {
            Logger.global().level(Level.INFO);
            try (Console.Binding io = Console.bind(first)) {
                adapter = ConsoleOutput.logging(Logger.global(), Level.INFO);
            }
            Logger.global().level(Level.ERROR);
            Console adapted = Console.builder().output(adapter).error(adapter).build();
            try (Console.Binding io = Console.bind(adapted)) {
                Console.global().out().println("no cycle");
            }
            assertEquals("no cycle" + System.lineSeparator(), first.recorder().output());
        } finally {
            Logger.global().level(saved);
        }
    }

    @Test
    void loggerRecorderAndConsoleRecorderCaptureTheirOwnTrafficExactlyOnce() {
        Console console = console(false);
        Logger backend = Logger.create(console, Level.WARN);
        try (Console.Binding io = Console.bind(console);
             Logger.Binding logging = Logger.bind(backend);
             Logger.Recorder recorder = Logger.recorder(Level.DEBUG).start()) {
            Console.global().out().println("channel");
            Logger.global().info("hidden");
            Logger.global().warn("visible");
            assertEquals("hidden" + System.lineSeparator() + "WARNING: visible" + System.lineSeparator(), recorder.output());
        }
        assertEquals("channel" + System.lineSeparator() + "WARNING: visible" + System.lineSeparator(), console.recorder().output());
    }

    private static Console console(boolean ansi) {
        return Console.builder().ansi(ansi).recorder(ConsoleRecorder.create()).build();
    }
}
