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

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;

import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.Logger.Recorder;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests {@link Console}.
 */
class ConsoleChannelsTest {

    @AfterEach
    void resetConfiguration() {
        GlobalConsole.resetConfiguration();
        Logger.global().level(Level.INFO);
    }

    @Test
    void testIndependentInputAndChannels() throws IOException {
        Fixture fixture = fixture(false, "answer\n");
        Console console = fixture.console;

        assertThat(console.in().readLine(), is("answer"));
        assertThat(console.out().raw(), org.hamcrest.Matchers.not(sameInstance(fixture.out)));
        assertThat(console.err().raw(), org.hamcrest.Matchers.not(sameInstance(fixture.err)));

        console.out().print("$(bold first)");
        console.out().println("$(red second)");
        console.out().printf("$(blue %s)", "third");
        console.err().println("$(yellow failure)");

        assertThat(fixture.outBuffer.text(), is("firstsecond" + System.lineSeparator() + "third"));
        assertThat(fixture.errBuffer.text(), is("failure" + System.lineSeparator()));
        assertThat(fixture.out.printCalls(), is(3));
        assertThat(fixture.err.printCalls(), is(1));
    }

    @Test
    void testEnabledRenderingAndRawBypass() {
        Fixture fixture = fixture(true, "");

        fixture.console.out().println("$(bold,red styled)");
        fixture.console.out().raw().print("literal $(bold text)");

        assertThat(fixture.outBuffer.text(),
                   is("\033[1;31mstyled\033[m" + System.lineSeparator() + "literal $(bold text)"));
        assertThat(fixture.console.render("$(blue value)"), is("\033[34mvalue\033[m"));
    }

    @Test
    void testChannelOperationsEachUseOnePrintCall() {
        Fixture fixture = fixture(false, "");

        fixture.console.out().print("one");
        fixture.console.out().println();
        fixture.console.out().println("two");
        fixture.console.out().printf("%s", "three");

        assertThat(fixture.out.printCalls(), is(4));
    }

    @Test
    void testConstructionSnapshotsAnsiMode() {
        GlobalConsole.enable();
        Fixture enabled = fixtureFromGlobal();
        GlobalConsole.disable();
        enabled.console.out().print("$(red enabled)");

        Fixture disabled = fixtureFromGlobal();
        GlobalConsole.enable();
        disabled.console.out().print("$(red disabled)");

        assertThat(enabled.outBuffer.text(), is("\033[31menabled\033[m"));
        assertThat(disabled.outBuffer.text(), is("disabled"));
    }

    @Test
    void testScopedLogSnapshotsRendererAndLevel() {
        Fixture fixture = fixture(true, "");
        Logger log = Logger.create(fixture.console).level(Level.WARN);

        GlobalConsole.disable();
        Logger.global().level(Level.DEBUG);
        log.debug("$(red hidden)");
        log.warn("$(blue visible)");

        assertThat(fixture.outBuffer.text(), is(""));
        assertThat(fixture.errBuffer.text(),
                   is("\033[1;33mwarning: \033[m\033[34mvisible\033[m" + System.lineSeparator()));
        assertThat(fixture.out.printCalls(), is(0));
        assertThat(fixture.err.printCalls(), is(1));
        assertThat(fixture.errBuffer.flushes(), is(1));
    }

    @Test
    void testEachLogEntryUsesOnePrintCall() {
        Fixture fixture = fixture(false, "");
        Logger logger = Logger.create(fixture.console).level(Level.INFO);

        logger.info("information");
        logger.warn("warning");
        logger.error("error");

        assertThat(fixture.outBuffer.text(), is("information" + System.lineSeparator()));
        assertThat(fixture.errBuffer.text(),
                   is("WARNING: warning" + System.lineSeparator() + "ERROR: error" + System.lineSeparator()));
        assertThat(fixture.out.printCalls(), is(1));
        assertThat(fixture.err.printCalls(), is(2));
        assertThat(fixture.outBuffer.flushes(), is(1));
        assertThat(fixture.errBuffer.flushes(), is(2));
    }

    @Test
    void testGlobalLogFollowsAnsiMutationsAndRecordsHiddenEntries() {
        Logger.global().level(Level.ERROR);
        Recorder recorder = Logger.recorder(Level.DEBUG);
        recorder.start();
        try (recorder) {
            GlobalConsole.disable();
            Logger.global().info("$(red plain)");
            GlobalConsole.enable();
            Logger.global().info("$(red ansi)");
        }

        assertThat(recorder.entries().toString(), is("[plain, \033[31mansi\033[m]"));
    }

    @Test
    void testFlushFlushesBothChannels() {
        Fixture fixture = fixture(false, "");

        fixture.console.flush();

        assertThat(fixture.outBuffer.flushes(), is(1));
        assertThat(fixture.errBuffer.flushes(), is(1));
    }

    @Test
    void testClearScreen() {
        assertConsole(TerminalControl::clearScreen, "\033[1;1H\033[2J");
        assertConsole(console -> console.clearScreen(7), "\033[7;1H\033[2J");
        assertConsole(console -> console.clearScreen(-3), "\033[1;1H\033[2J");
    }

    @Test
    void testRewriteLine() {
        assertConsole(console -> console.rewriteLine("word"), "\033[4Dword");
        assertConsole(console -> console.rewriteLine("$(red word)"), "\033[4D\033[31mword\033[m");
        assertConsole(console -> console.rewriteLine(2, "word"), "\033[2Dword");
        assertConsole(console -> console.rewriteLine(0, "word"), "word");
        assertConsole(console -> console.rewriteLine(-2, "word"), "\033[2Cword");
        assertConsole(console -> console.rewriteLine(Integer.MIN_VALUE, "word"), "\033[2147483648Cword");
    }

    @Test
    void testCursorVisibilityAndReset() {
        assertConsole(TerminalControl::hideCursor, "\033[?25l");
        assertConsole(TerminalControl::showCursor, "\033[?25h");

        Fixture fixture = fixture(true, "");
        new TerminalControl(fixture.console).reset();
        assertThat(fixture.outBuffer.text(), is("\033[m" + System.lineSeparator()));
        assertThat(fixture.outBuffer.flushes(), is(1));
    }

    @Test
    void testDisabledOperationsDoNotWriteOrFlush() {
        Fixture fixture = fixture(false, "");
        Console console = fixture.console;

        assertThat(new TerminalControl(console).clearScreen(), is(false));
        assertThat(new TerminalControl(console).clearScreen(7), is(false));
        assertThat(new TerminalControl(console).rewriteLine("word"), is(false));
        assertThat(new TerminalControl(console).rewriteLine(-2, "word"), is(false));
        assertThat(new TerminalControl(console).hideCursor(), is(false));
        assertThat(new TerminalControl(console).showCursor(), is(false));
        new TerminalControl(console).reset();

        assertThat(fixture.outBuffer.text(), is(""));
        assertThat(fixture.outBuffer.flushes(), is(0));
    }

    private static void assertConsole(ConsoleOperation operation, String expected) {
        Fixture fixture = fixture(true, "");

        assertThat(operation.run(new TerminalControl(fixture.console)), is(true));
        assertThat(fixture.outBuffer.text(), is(expected));
        assertThat(fixture.outBuffer.flushes(), is(1));
        assertThat(fixture.errBuffer.text(), is(""));
    }

    private static Fixture fixtureFromGlobal() {
        TrackingOutputStream outBuffer = new TrackingOutputStream();
        TrackingOutputStream errBuffer = new TrackingOutputStream();
        TrackingPrintStream out = new TrackingPrintStream(outBuffer);
        TrackingPrintStream err = new TrackingPrintStream(errBuffer);
        Console console = Console.builder().input(new BufferedReader(new StringReader(""))).output(out).error(err).build();
        return new Fixture(console, out, err, outBuffer, errBuffer);
    }

    private static Fixture fixture(boolean enabled, String input) {
        TrackingOutputStream outBuffer = new TrackingOutputStream();
        TrackingOutputStream errBuffer = new TrackingOutputStream();
        TrackingPrintStream out = new TrackingPrintStream(outBuffer);
        TrackingPrintStream err = new TrackingPrintStream(errBuffer);
        Console console = Console.builder().input(new BufferedReader(new StringReader(input))).output(out).error(err).ansi(enabled).build();
        return new Fixture(console, out, err, outBuffer, errBuffer);
    }

    @FunctionalInterface
    private interface ConsoleOperation {
        boolean run(TerminalControl console);
    }

    private static final class Fixture {
        private final Console console;
        private final TrackingPrintStream out;
        private final TrackingPrintStream err;
        private final TrackingOutputStream outBuffer;
        private final TrackingOutputStream errBuffer;

        private Fixture(Console console,
                        TrackingPrintStream out,
                        TrackingPrintStream err,
                        TrackingOutputStream outBuffer,
                        TrackingOutputStream errBuffer) {
            this.console = console;
            this.out = out;
            this.err = err;
            this.outBuffer = outBuffer;
            this.errBuffer = errBuffer;
        }
    }

    private static final class TrackingPrintStream extends PrintStream {
        private int printCalls;

        private TrackingPrintStream(TrackingOutputStream output) {
            super(output, false, StandardCharsets.UTF_8);
        }

        @Override
        public void write(byte[] value, int offset, int length) {
            printCalls++;
            super.write(value, offset, length);
        }

        private int printCalls() {
            return printCalls;
        }
    }

    private static final class TrackingOutputStream extends ByteArrayOutputStream {
        private int flushes;

        @Override
        public void flush() throws IOException {
            flushes++;
            super.flush();
        }

        private int flushes() {
            return flushes;
        }

        private String text() {
            return new String(toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
