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
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URL;
import java.net.URLClassLoader;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.common.logging.Logger.Formatter;
import io.helidon.build.common.logging.Logger.Level;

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
        Logger first = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.WARN, Formatter.current());
        Logger second = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.DEBUG, Formatter.current());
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
            Logger scoped = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Logger.global().level(),
                    Formatter.current());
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
        Logger logger = Logger.create(console.out().printStream(), console.err().printStream(), Level.DEBUG);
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
        Console ansi = Console.builder().output(ConsoleOutput.create(out, Ansi.ansi()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), Ansi.ansi())).build();
        Console plain = Console.builder().error(err).build();
        Logger logger = Logger.create(ansi.out().printStream(), plain.err().printStream(), Level.INFO, Formatter.ansi());

        logger.info("$(blue info)");
        logger.warn("$(blue warn)");

        assertEquals("\033[34minfo\033[m" + System.lineSeparator(), out.toString(UTF_8));
        assertEquals("\033[1;33mwarning: \033[m\033[34mwarn\033[m" + System.lineSeparator(), err.toString(UTF_8));
    }

    @Test
    void outputFactoryUsesTheSuppliedFormatter() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, UTF_8);
        Logger logger = Logger.create(out, PrintStreams.DEVNULL, Level.INFO,
                (level, thrown, message, args) -> level + " " + String.format(message, args));

        logger.info("hello %s", "world");

        assertEquals("INFO hello world" + System.lineSeparator(), bytes.toString(UTF_8));
    }

    @Test
    void runWithRestoresBindingsAndUsesTheExplicitLevel() {
        Logger outer = Logger.create(Level.ERROR);
        Logger inner = Logger.create(Level.DEBUG);
        Logger previous = Logger.current();
        Logger.runWith(outer, () -> {
            assertSame(outer, Logger.current());
            assertThrows(IllegalStateException.class, () -> Logger.runWith(inner, () -> {
                assertEquals(Level.DEBUG, Logger.global().level());
                throw new IllegalStateException("failed");
            }));
            assertSame(outer, Logger.current());
            assertEquals(Level.ERROR, Logger.global().level());
        });
        assertSame(previous, Logger.current());
    }

    @Test
    void runWithRestoresConsoleAndLoggerAfterACheckedException() {
        Console previousConsole = Console.current();
        Logger previousLogger = Logger.current();
        Console console = Console.builder().build();
        Logger logger = Logger.create(Level.DEBUG);
        IOException failure = new IOException("failed");

        IOException thrown = assertThrows(IOException.class, () ->
                Logger.runWith(logger, () -> Console.runWith(console, () -> {
                    assertSame(logger, Logger.current());
                    assertSame(console, Console.current());
                    throw failure;
                })));
        assertSame(failure, thrown);
        assertSame(previousConsole, Console.current());
        assertSame(previousLogger, Logger.current());
    }

    @Test
    void callWithReturnsTheResultAndRestoresTheBinding() {
        Logger previous = Logger.current();
        Logger logger = Logger.create(Level.DEBUG);

        Level level = Logger.callWith(logger, () -> {
            assertSame(logger, Logger.current());
            return Logger.global().level();
        });

        assertEquals(Level.DEBUG, level);
        assertSame(previous, Logger.current());
    }

    @Test
    void callWithRestoresTheBindingAfterACheckedException() {
        Logger previous = Logger.current();
        Logger logger = Logger.create(Level.DEBUG);
        IOException failure = new IOException("failed");

        IOException thrown = assertThrows(IOException.class, () -> Logger.callWith(logger, () -> {
            assertSame(logger, Logger.current());
            throw failure;
        }));

        assertSame(failure, thrown);
        assertSame(previous, Logger.current());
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
