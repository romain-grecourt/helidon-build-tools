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
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.PrintStreams;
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
        Logger first = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.WARN, Formatter.plain());
        Logger second = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG, Formatter.plain());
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
            Logger scoped = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, global.level(), Formatter.plain());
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
        assertInitialLevel(Level.INFO);
        assertInitialLevel(Level.VERBOSE, "-D" + Logger.LEVEL_PROPERTY + "=verbose");
    }

    @Test
    void testNullMessagesArgumentsAndThrowableHandling() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Logger logger = Logger.create(new PrintStream(out, false, UTF_8), new PrintStream(err, false, UTF_8),
                                      Level.DEBUG, Formatter.plain());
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
    void outputFactoryUsesTheSuppliedFormatterForBothStreams() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Logger logger = Logger.create(new PrintStream(out, false, UTF_8), new PrintStream(err, false, UTF_8),
                                      Level.INFO, Formatter.ansi());

        logger.info("$(blue info)");
        logger.warn("$(blue warn)");

        assertEquals("\033[34minfo\033[m" + System.lineSeparator(), out.toString(UTF_8));
        assertEquals("\033[1;33mwarning: \033[m\033[34mwarn\033[m" + System.lineSeparator(), err.toString(UTF_8));
    }

    @Test
    void eachVisibleEntryWritesAndFlushesItsDestinationOnce() {
        TrackingOutputStream out = new TrackingOutputStream();
        TrackingOutputStream err = new TrackingOutputStream();
        Logger logger = Logger.create(new PrintStream(out, false, UTF_8), new PrintStream(err, false, UTF_8),
                                      Level.INFO, Formatter.plain());

        logger.debug("hidden");
        logger.info("information");
        logger.warn("warning");
        logger.error("error");

        String eol = System.lineSeparator();
        assertEquals("information" + eol, out.toString(UTF_8));
        assertEquals("WARNING: warning" + eol + "ERROR: error" + eol, err.toString(UTF_8));
        assertEquals(1, out.writes);
        assertEquals(2, err.writes);
        assertEquals(1, out.flushes);
        assertEquals(2, err.flushes);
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
    void recorderCapturesTheGlobalDelegateBeforeBinding() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream err = new PrintStream(bytes, true, UTF_8);
        Logger delegate = Logger.create(PrintStreams.DEVNULL, err, Level.WARN, Formatter.plain());
        Logger global = Logger.global();
        Formatter capture = (level, thrown, message, args) -> "captured " + message;
        LoggerRecorder recorder = Logger.callWith(delegate, () -> LoggerRecorder.create(global, capture, Level.DEBUG));

        Logger.runWith(recorder, () -> {
            global.debug("debug");
            global.warn("warn");
        });

        assertEquals(List.of("captured debug", "captured warn"), recorder.entries());
        assertEquals("WARNING: warn" + System.lineSeparator(), bytes.toString(UTF_8));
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
    void runWithRestoresTheLoggerAfterACheckedException() {
        Logger previousLogger = Logger.current();
        Logger logger = Logger.create(Level.DEBUG);
        IOException failure = new IOException("failed");

        IOException thrown = assertThrows(IOException.class, () -> Logger.runWith(logger, () -> {
            assertSame(logger, Logger.current());
            throw failure;
        }));
        assertSame(failure, thrown);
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

    private static void assertInitialLevel(Level expected, String... jvmArgs) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of(jvmArgs));
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), Startup.class.getName()));
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            assertTrue(process.waitFor(10, TimeUnit.SECONDS), "Logger startup process timed out");
            String output = new String(process.getInputStream().readAllBytes(), UTF_8);
            assertEquals(0, process.exitValue(), output);
            assertEquals((expected.name() + System.lineSeparator()).repeat(2), output);
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class Startup {
        public static void main(String[] args) {
            Logger logger = Logger.global();
            System.out.println(logger.level());
            System.setProperty(Logger.LEVEL_PROPERTY, "error");
            System.out.println(logger.level());
        }
    }

    private static final class TrackingOutputStream extends ByteArrayOutputStream {
        private int writes;
        private int flushes;

        @Override
        public synchronized void write(byte[] bytes, int offset, int length) {
            writes++;
            super.write(bytes, offset, length);
        }

        @Override
        public void flush() {
            flushes++;
        }
    }
}
