/*
 * Copyright (c) 2021, 2026 Oracle and/or its affiliates.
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

import java.io.ByteArrayOutputStream;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.AnsiEscapes;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.Logger.Recorder;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoggerTest {

    @Test
    void testMutableLevelsAreIndependent() {
        Logger first = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.WARN, AnsiState.enabled());
        Logger second = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.DEBUG, AnsiState.enabled());
        assertSame(first, first.level(Level.INFO));
        assertEquals(Level.INFO, first.level());
        assertEquals(Level.DEBUG, second.level());
        for (Level level : Level.values()) {
            assertEquals(level.ordinal() >= Level.INFO.ordinal(), first.isEnabled(level));
            assertTrue(second.isEnabled(level));
        }
        assertThrows(NullPointerException.class, () -> first.level(null));
    }

    @Test
    void testGlobalLevelIsDynamicAndCreatedLoggersCaptureIt() {
        Logger global = Logger.global();
        Level saved = global.level();
        try {
            global.level(Level.ERROR);
            Logger scoped = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Logger.global().level(), AnsiState.enabled());
            global.level(Level.DEBUG);
            assertSame(global, Logger.global());
            assertTrue(global.isEnabled(Level.DEBUG));
            assertFalse(scoped.isEnabled(Level.INFO));
            scoped.level(Level.VERBOSE);
            assertEquals(Level.DEBUG, global.level());
            assertTrue(scoped.isEnabled(Level.INFO));
        } finally {
            global.level(saved);
        }
    }

    @Test
    void testGlobalInitializesFromPropertyOnceAndDefaultsToInfo() throws Exception {
        String saved = System.getProperty(Logger.LEVEL_PROPERTY);
        try {
            System.clearProperty(Logger.LEVEL_PROPERTY);
            assertInitialLevel("INFO");
            System.setProperty(Logger.LEVEL_PROPERTY, "verbose");
            assertInitialLevel("VERBOSE");
        } finally {
            if (saved == null) {
                System.clearProperty(Logger.LEVEL_PROPERTY);
            } else {
                System.setProperty(Logger.LEVEL_PROPERTY, saved);
            }
        }
    }

    @Test
    void testConsoleInitializationLeavesLoggerConfigurationUntouched() throws Exception {
        String saved = System.getProperty(Logger.LEVEL_PROPERTY);
        URL location = Logger.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{location}, ClassLoader.getPlatformClassLoader())) {
            System.setProperty(Logger.LEVEL_PROPERTY, "verbose");
            Class<?> consoleType = loader.loadClass(Console.class.getName());
            Object console = consoleType.getMethod("global").invoke(null);
            Class<?> loggerType = loader.loadClass(Logger.class.getName());
            Object logger = loggerType.getMethod("global").invoke(null);
            System.setProperty(Logger.LEVEL_PROPERTY, "debug");
            assertEquals("DEBUG", loggerType.getMethod("level").invoke(logger).toString());
            System.setProperty(Logger.LEVEL_PROPERTY, "error");
            assertEquals("DEBUG", loggerType.getMethod("level").invoke(logger).toString());
        } finally {
            if (saved == null) {
                System.clearProperty(Logger.LEVEL_PROPERTY);
            } else {
                System.setProperty(Logger.LEVEL_PROPERTY, saved);
            }
        }
    }

    @Test
    void testNullMessagesArgumentsAndThrowableHandling() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Console console = Console.builder().output(out).error(err).build();
        Logger logger = Logger.create(console.out().printStream(), console.err().printStream(),
                Level.DEBUG, console.out().ansi());
        Object[] arguments = {null};
        logger.info(null, arguments);
        assertEquals(null, arguments[0]);
        logger.info("%s", arguments);
        assertEquals("<null>", arguments[0]);
        logger.info("no arguments", (Object[]) null);
        logger.info();
        logger.warn(new IllegalStateException("ignored"), "warn");
        logger.error(new IllegalStateException("ignored"), "error");
        String eol = System.lineSeparator();
        assertEquals("<null>" + eol + "<null>" + eol + "no arguments" + eol + eol, out.toString(UTF_8));
        assertEquals("WARNING: warn" + eol + "ERROR: error" + eol, err.toString(UTF_8));
        assertThrows(NullPointerException.class, () -> logger.log(null, "invalid"));
    }

    @Test
    void outputFactoryUsesTheExplicitAnsiModeForBothStreams() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Console ansi = Console.builder().output(out).ansi(true).build();
        Console plain = Console.builder().error(err).build();
        Logger logger = Logger.create(ansi.out().printStream(), plain.err().printStream(), Level.INFO, ansi.out().ansi());

        logger.info("$(blue info)");
        logger.warn("$(blue warn)");

        assertEquals("\033[34minfo\033[m" + System.lineSeparator(), out.toString(UTF_8));
        assertEquals("\033[1;33mwarning: \033[m\033[34mwarn\033[m" + System.lineSeparator(), err.toString(UTF_8));
    }

    @Test
    void testNestedRecordersCaptureOnlyInnermostAcrossLoggers() {
        Logger first = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.ERROR, AnsiState.enabled());
        Logger second = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.ERROR, AnsiState.enabled());
        Recorder outer = Logger.recorder(Level.DEBUG);
        first.info("inactive");
        assertTrue(outer.entries().isEmpty());
        try (outer) {
            outer.start();
            first.debug("outer before");
            try (Recorder inner = Logger.recorder(Level.INFO).start()) {
                second.debug("hidden from both recorders");
                first.info("inner");
                assertEquals(List.of("inner"), inner.entries());
                assertTrue(inner.entries().isEmpty());
            }
            second.verbose("outer after");
        }
        assertEquals(List.of("outer before", "outer after"),
                outer.entries().stream().map(AnsiEscapes::strip).collect(Collectors.toList()));
        assertTrue(outer.entries().isEmpty());
        assertSame(outer, outer.start());
        outer.close();
    }

    @Test
    void testRecordersAreThreadLocalAndReadsDrain() throws Exception {
        Logger logger = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.ERROR, AnsiState.enabled());
        AtomicReference<List<String>> otherThread = new AtomicReference<>();
        try (Recorder recorder = Logger.recorder(Level.INFO).start()) {
            Thread thread = new Thread(() -> {
                logger.info("no recorder on this thread");
                try (Recorder other = Logger.recorder(Level.DEBUG).start()) {
                    logger.info("other thread");
                    otherThread.set(other.entries());
                }
            });
            thread.start();
            thread.join();
            logger.info("main thread");
            assertEquals(List.of("other thread"), otherThread.get());
            assertEquals(List.of("main thread"), recorder.entries());
            recorder.addEntry("first\nsecond");
            assertEquals(List.of("first", "second"), recorder.lines());
            assertEquals("", recorder.output());
            recorder.addEntry("last");
            assertEquals("last" + System.lineSeparator(), recorder.output());
            assertTrue(recorder.entries().isEmpty());
        }
    }

    private static void assertInitialLevel(String expected) throws Exception {
        URL location = Logger.class.getProtectionDomain().getCodeSource().getLocation();
        try (URLClassLoader loader = new URLClassLoader(new URL[]{location}, ClassLoader.getPlatformClassLoader())) {
            Class<?> consoleType = loader.loadClass(Console.class.getName());
            Object console = consoleType.getMethod("global").invoke(null);
            Class<?> type = loader.loadClass(Logger.class.getName());
            Object logger = type.getMethod("global").invoke(null);
            assertEquals(expected, type.getMethod("level").invoke(logger).toString());
            System.setProperty(Logger.LEVEL_PROPERTY, "error");
            assertEquals(expected, type.getMethod("level").invoke(logger).toString());
        }
    }
}
