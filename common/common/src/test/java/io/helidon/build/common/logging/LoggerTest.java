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
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger.Formatter;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.sameInstance;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LoggerTest {

    @Test
    void testIndependentLevels() {
        var first = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.WARN, Formatter.plain());
        var second = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG, Formatter.plain());
        assertThat(first.level(Level.INFO), sameInstance(first));
        assertThat(first.level(), is(Level.INFO));
        assertThat(second.level(), is(Level.DEBUG));
        for (var level : Level.values()) {
            assertThat(first.isEnabled(level), is(level.ordinal() >= Level.INFO.ordinal()));
            assertThat(second.isEnabled(level), is(true));
        }
        assertThrows(NullPointerException.class, () -> first.level(null));
    }

    @Test
    void testGlobalLevelStaysLive() {
        var global = Logger.global();
        var saved = global.level();
        try {
            global.level(Level.ERROR);
            var scoped = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, global.level(), Formatter.plain());
            global.level(Level.DEBUG);
            assertThat(Logger.global(), sameInstance(global));
            assertThat(global.isEnabled(Level.DEBUG), is(true));
            assertThat(scoped.isEnabled(Level.INFO), is(false));
            scoped.level(Level.VERBOSE);
            assertThat(global.level(), is(Level.DEBUG));
            assertThat(scoped.isEnabled(Level.INFO), is(true));
        } finally {
            global.level(saved);
        }
    }

    @Test
    void testReadsInitialLevelOnce() throws Exception {
        assertInitialLevel(Level.INFO);
        assertInitialLevel(Level.VERBOSE, "-D" + Logger.LEVEL_PROPERTY + "=verbose");
    }

    @Test
    void testFormatsNullsAndFailures() {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        var logger = Logger.create(new PrintStream(out, false, UTF_8), new PrintStream(err, false, UTF_8),
                                      Level.DEBUG, Formatter.plain());
        var arguments = new Object[]{null};
        logger.info(null, arguments);
        assertThat(arguments[0], nullValue());
        logger.info("%s", arguments);
        assertThat(arguments[0], is("<null>"));
        logger.info("no arguments", (Object[]) null);
        logger.info();
        logger.warn(new IllegalStateException("ignored"), "warn");
        logger.error(new IllegalStateException("ignored"), "error");
        var eol = System.lineSeparator();
        assertThat(out.toString(UTF_8), is("<null>" + eol + "<null>" + eol + "no arguments" + eol + eol));
        assertThat(err.toString(UTF_8), is("WARNING: warn" + eol + "ERROR: error" + eol));
        assertThrows(NullPointerException.class, () -> logger.log(null, "invalid"));
    }

    @Test
    void testFormatterAppliesToBothStreams() {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();
        var logger = Logger.create(new PrintStream(out, false, UTF_8), new PrintStream(err, false, UTF_8),
                                      Level.INFO, Formatter.ansi());

        logger.info("$(blue info)");
        logger.warn("$(blue warn)");

        assertThat(out.toString(UTF_8), is("\033[34minfo\033[m" + System.lineSeparator()));
        assertThat(err.toString(UTF_8), is("\033[1;33mwarning: \033[m\033[34mwarn\033[m" + System.lineSeparator()));
    }

    @Test
    void testFormatsOnce() {
        var bytes = new ByteArrayOutputStream();
        var out = new PrintStream(bytes, false, UTF_8);
        var logger = Logger.create(out, PrintStreams.DEVNULL, Level.INFO, Formatter.plain());

        logger.info("$(red %s) 100%%", "%s");

        assertThat(bytes.toString(UTF_8), is("%s 100%" + System.lineSeparator()));
    }

    @Test
    void testPreservesPercentSignsWithoutArguments() {
        var bytes = new ByteArrayOutputStream();
        var out = new PrintStream(bytes, false, UTF_8);
        var logger = Logger.create(out, PrintStreams.DEVNULL, Level.INFO, Formatter.plain());

        logger.info("Progress: 100%");
        logger.info("$(red %n %% %s)", (Object[]) null);

        var eol = System.lineSeparator();
        assertThat(bytes.toString(UTF_8), is("Progress: 100%" + eol + "%n %% %s" + eol));
    }

    @Test
    void testWritesEachEntryOnce() {
        var out = new TrackingOutputStream();
        var err = new TrackingOutputStream();
        var stdout = new PrintStream(out, false, UTF_8) { };
        var stderr = new PrintStream(err, false, UTF_8) { };
        var logger = Logger.create(stdout, stderr, Level.INFO, Formatter.plain());

        logger.debug("hidden");
        logger.info("information");
        logger.warn("warning");
        logger.error("error");

        var eol = System.lineSeparator();
        assertThat(out.toString(UTF_8), is("information" + eol));
        assertThat(err.toString(UTF_8), is("WARNING: warning" + eol + "ERROR: error" + eol));
        assertThat(out.writes, is(1));
        assertThat(err.writes, is(2));
        assertThat(out.flushes, is(0));
        assertThat(err.flushes, is(0));
    }

    @Test
    void testUsesSuppliedFormatter() {
        var bytes = new ByteArrayOutputStream();
        var out = new PrintStream(bytes, true, UTF_8);
        var logger = Logger.create(out, PrintStreams.DEVNULL, Level.INFO,
                (level, thrown, message, args) -> level + " " + String.format(message, args));

        logger.info("hello %s", "world");

        assertThat(bytes.toString(UTF_8), is("INFO hello world" + System.lineSeparator()));
    }

    @Test
    void testGlobalFormatterIsStable() {
        assertThat(Formatter.global(), sameInstance(Formatter.global()));
    }

    @Test
    void testPrefixesFollowAnsiState() {
        AnsiState.disable();
        try {
            var formatter = Formatter.global();
            var plain = Formatter.current();
            assertThat(plain, sameInstance(Formatter.plain()));
            assertThat(Formatter.ansi().format(Level.WARN, null, "message"), is("\033[1;33mwarning: \033[mmessage"));
            assertThat(formatter.format(Level.WARN, null, "message"), is("WARNING: message"));
            assertThat(formatter.format(Level.ERROR, null, "message"), is("ERROR: message"));

            AnsiState.enable();
            var ansi = Formatter.current();
            assertThat(ansi, sameInstance(Formatter.ansi()));
            assertThat(plain.format(Level.WARN, null, "message"), is("WARNING: message"));
            assertThat(formatter.format(Level.WARN, null, "message"), is("\033[1;33mwarning: \033[mmessage"));
            assertThat(formatter.format(Level.ERROR, null, "message"),
                       is("\033[31merror: \033[m\033[3;31mmessage\033[m"));

            AnsiState.disable();
            assertThat(ansi.format(Level.WARN, null, "message"), is("\033[1;33mwarning: \033[mmessage"));
            assertThat(formatter.format(Level.WARN, null, "message"), is("WARNING: message"));
            assertThat(formatter.format(Level.ERROR, null, "message"), is("ERROR: message"));
        } finally {
            AnsiState.reset();
        }
    }

    @Test
    void testFormatsThrowables() {
        var failure = new RuntimeException("failure");
        var tracePrefix = "message" + System.lineSeparator() + "java.lang.RuntimeException: failure";

        var plainFormatter = Formatter.plain();
        var plain = plainFormatter.format(Level.DEBUG, failure, "message");
        assertThat(plain, startsWith(tracePrefix));
        assertThat(Ansi.isStyled(plain), is(false));
        assertThat(plainFormatter.format(Level.VERBOSE, failure, "message"),
                   is("message" + System.lineSeparator() + failure));

        var ansiFormatter = Formatter.ansi();
        var ansi = ansiFormatter.format(Level.DEBUG, failure, "message");
        assertThat(ansi, startsWith("\033[3m" + tracePrefix));
        assertThat(ansi, endsWith("\033[m"));
        assertThat(ansiFormatter.format(Level.VERBOSE, failure, "message"),
                   is("\033[3mmessage" + System.lineSeparator() + failure + "\033[m"));
    }

    @Test
    void testRecorderCapturesDelegate() {
        var bytes = new ByteArrayOutputStream();
        var err = new PrintStream(bytes, true, UTF_8);
        var delegate = Logger.create(PrintStreams.DEVNULL, err, Level.WARN, Formatter.plain());
        var global = Logger.global();
        Formatter capture = (level, thrown, message, args) -> "captured " + message;
        var recorder = Logger.callWith(delegate, () -> LoggerRecorder.create(global, capture, Level.DEBUG));

        Logger.runWith(recorder, () -> {
            global.debug("debug");
            global.warn("warn");
        });

        assertThat(recorder.entries(), is(List.of("captured debug", "captured warn")));
        assertThat(bytes.toString(UTF_8), is("WARNING: warn" + System.lineSeparator()));
    }

    @Test
    void testNestedRecorders() {
        var logger = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG);
        var outer = LoggerRecorder.create(logger, Formatter.plain(), Level.DEBUG);
        var inner = LoggerRecorder.create(outer, Formatter.plain(), Level.WARN);

        inner.debug("debug message");
        inner.warn("warning message");
        inner.warn((String) null);

        assertThat(inner.entries(), is(List.of("WARNING: warning message", "WARNING: <null>")));
        assertThat(outer.entries(), is(List.of("debug message", "WARNING: warning message", "WARNING: <null>")));
    }

    @Test
    void testRunWithScopesTheLevel() {
        var outer = Logger.create(Level.ERROR);
        var inner = Logger.create(Level.DEBUG);
        var previous = Logger.current();
        Logger.runWith(outer, () -> {
            assertThat(Logger.current(), sameInstance(outer));
            assertThrows(IllegalStateException.class, () -> Logger.runWith(inner, () -> {
                assertThat(Logger.global().level(), is(Level.DEBUG));
                throw new IllegalStateException("failed");
            }));
            assertThat(Logger.current(), sameInstance(outer));
            assertThat(Logger.global().level(), is(Level.ERROR));
        });
        assertThat(Logger.current(), sameInstance(previous));
    }

    @Test
    void testRunWithRestoresOnFailure() {
        var previousLogger = Logger.current();
        var logger = Logger.create(Level.DEBUG);
        var failure = new IOException("failed");

        var thrown = assertThrows(IOException.class, () -> Logger.runWith(logger, () -> {
            assertThat(Logger.current(), sameInstance(logger));
            throw failure;
        }));
        assertThat(thrown, sameInstance(failure));
        assertThat(Logger.current(), sameInstance(previousLogger));
    }

    @Test
    void testCallWithReturnsResult() {
        var previous = Logger.current();
        var logger = Logger.create(Level.DEBUG);

        var level = Logger.callWith(logger, () -> {
            assertThat(Logger.current(), sameInstance(logger));
            return Logger.global().level();
        });

        assertThat(level, is(Level.DEBUG));
        assertThat(Logger.current(), sameInstance(previous));
    }

    @Test
    void testCallWithRestoresOnFailure() {
        var previous = Logger.current();
        var logger = Logger.create(Level.DEBUG);
        var failure = new IOException("failed");

        var thrown = assertThrows(IOException.class, () -> Logger.callWith(logger, () -> {
            assertThat(Logger.current(), sameInstance(logger));
            throw failure;
        }));

        assertThat(thrown, sameInstance(failure));
        assertThat(Logger.current(), sameInstance(previous));
    }

    private static void assertInitialLevel(Level expected, String... jvmArgs) throws Exception {
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "java").toString());
        command.addAll(List.of(jvmArgs));
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), Startup.class.getName()));
        var process = new ProcessBuilder(command).redirectErrorStream(true).start();
        try {
            assertThat("Logger startup process timed out", process.waitFor(10, TimeUnit.SECONDS), is(true));
            var output = new String(process.getInputStream().readAllBytes(), UTF_8);
            assertThat(output, process.exitValue(), is(0));
            assertThat(output, is((expected.name() + System.lineSeparator()).repeat(2)));
        } finally {
            process.destroyForcibly();
        }
    }

    public static final class Startup {
        public static void main(String[] args) {
            var logger = Logger.global();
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
