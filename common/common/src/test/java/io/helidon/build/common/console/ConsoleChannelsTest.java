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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests {@link Console}.
 */
class ConsoleChannelsTest {

    private static final Logger LOGGER = Logger.global();

    @AfterEach
    void resetConfiguration() {
        AnsiState.reset();
        LOGGER.level(Level.INFO);
    }

    @Test
    void testIndependentInputAndChannels() throws IOException {
        Fixture fixture = fixture(false, "answer\n");
        Console console = fixture.console;

        assertThat(console.in().readLine(), is("answer"));
        assertThat(console.out(), org.hamcrest.Matchers.not(sameInstance(fixture.outBuffer)));
        assertThat(console.err(), org.hamcrest.Matchers.not(sameInstance(fixture.errBuffer)));

        console.out().render("$(bold first)");
        console.out().renderLine("$(red second)");
        console.out().render("$(blue %s)", "third");
        console.err().renderLine("$(yellow failure)");

        assertThat(fixture.outBuffer.text(), is("firstsecond" + System.lineSeparator() + "third"));
        assertThat(fixture.errBuffer.text(), is("failure" + System.lineSeparator()));
        assertThat(fixture.outBuffer.writes(), is(3));
        assertThat(fixture.errBuffer.writes(), is(1));
    }

    @Test
    void testEnabledRenderingAndRawBypass() {
        Fixture fixture = fixture(true, "");

        fixture.console.out().renderLine("$(bold,red styled)");
        fixture.console.out().print("literal $(bold text)");

        assertThat(fixture.outBuffer.text(),
                   is("\033[1;31mstyled\033[m" + System.lineSeparator() + "literal $(bold text)"));
        assertThat(fixture.console.out().renderText("$(blue value)"), is("\033[34mvalue\033[m"));
    }

    @Test
    void testChannelOperationsEachUseOneWrite() {
        Fixture fixture = fixture(false, "");

        fixture.console.out().render("one");
        fixture.console.out().println();
        fixture.console.out().renderLine("two");
        fixture.console.out().render("%s", "three");

        assertThat(fixture.outBuffer.writes(), is(4));
    }

    @Test
    void testDerivedProcessOutputFollowsAnsiStateAtRenderTime() {
        AnsiState.enable();
        Fixture fixture = fixtureFromGlobal();
        AnsiState.disable();
        fixture.console.out().render("$(red plain)");
        AnsiState.enable();
        fixture.console.out().render("$(red styled)");

        assertThat(fixture.outBuffer.text(), is("plain\033[31mstyled\033[m"));
    }

    @Test
    void testScopedLogSnapshotsRendererAndLevel() {
        Fixture fixture = fixture(true, "");
        Logger log = Logger.create(fixture.console.out().printStream(), fixture.console.err().printStream(),
                Level.WARN, Logger.Formatter.ansi());

        AnsiState.disable();
        LOGGER.level(Level.DEBUG);
        log.debug("$(red hidden)");
        log.warn("$(blue visible)");

        assertThat(fixture.outBuffer.text(), is(""));
        assertThat(fixture.errBuffer.text(),
                   is("\033[1;33mwarning: \033[m\033[34mvisible\033[m" + System.lineSeparator()));
        assertThat(fixture.outBuffer.writes(), is(0));
        assertThat(fixture.errBuffer.writes(), is(1));
        assertThat(fixture.errBuffer.flushes(), is(1));
    }

    @Test
    void testEachLogEntryUsesOneWrite() {
        Fixture fixture = fixture(false, "");
        Logger logger = Logger.create(fixture.console.out().printStream(), fixture.console.err().printStream(),
                Level.INFO);

        logger.info("information");
        logger.warn("warning");
        logger.error("error");

        assertThat(fixture.outBuffer.text(), is("information" + System.lineSeparator()));
        assertThat(fixture.errBuffer.text(),
                   is("WARNING: warning" + System.lineSeparator() + "ERROR: error" + System.lineSeparator()));
        assertThat(fixture.outBuffer.writes(), is(1));
        assertThat(fixture.errBuffer.writes(), is(2));
        assertThat(fixture.outBuffer.flushes(), is(1));
        assertThat(fixture.errBuffer.flushes(), is(2));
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
        terminal(fixture.console).reset();
        assertThat(fixture.outBuffer.text(), is("\033[m" + System.lineSeparator()));
        assertThat(fixture.outBuffer.flushes(), is(1));
    }

    @Test
    void testDisabledOperationsDoNotWriteOrFlush() {
        Fixture fixture = fixture(false, "");
        AnsiState.disable();
        TerminalControl terminal = terminal(fixture.console);

        assertThat(terminal.clearScreen(), is(false));
        assertThat(terminal.clearScreen(7), is(false));
        assertThat(terminal.rewriteLine("word"), is(false));
        assertThat(terminal.rewriteLine(-2, "word"), is(false));
        assertThat(terminal.hideCursor(), is(false));
        assertThat(terminal.showCursor(), is(false));
        terminal.reset();

        assertThat(fixture.outBuffer.text(), is(""));
        assertThat(fixture.outBuffer.flushes(), is(0));
    }

    @Test
    void testTerminalRetainsOutputAndFollowsAnsiState() {
        Fixture first = fixture(true, "");
        Fixture second = fixture(true, "");
        AnsiState.disable();
        TerminalControl terminal = terminal(first.console);

        Console.runWith(second.console, () -> {
            AnsiState.enable();
            assertThat(terminal.hideCursor(), is(true));
            AnsiState.disable();
            assertThat(terminal.showCursor(), is(false));
            AnsiState.enable();
            assertThat(terminal.showCursor(), is(true));
        });

        assertThat(first.outBuffer.text(), is("\033[?25l\033[?25h"));
        assertThat(first.outBuffer.flushes(), is(2));
        assertThat(second.outBuffer.text(), is(""));
        assertThat(second.outBuffer.flushes(), is(0));
    }

    private static void assertConsole(ConsoleOperation operation, String expected) {
        Fixture fixture = fixture(true, "");
        AnsiState.enable();

        assertThat(operation.run(terminal(fixture.console)), is(true));
        assertThat(fixture.outBuffer.text(), is(expected));
        assertThat(fixture.outBuffer.flushes(), is(1));
        assertThat(fixture.errBuffer.text(), is(""));
    }

    private static TerminalControl terminal(Console console) {
        try (Console.Binding ignored = Console.bind(console)) {
            return new TerminalControl();
        }
    }

    private static Fixture fixtureFromGlobal() {
        TrackingOutputStream outBuffer = new TrackingOutputStream();
        TrackingOutputStream errBuffer = new TrackingOutputStream();
        Console console = Console.builder()
                .from(Console.global())
                .input(ConsoleInput.empty())
                .output(outBuffer)
                .error(errBuffer)
                .build();
        return new Fixture(console, outBuffer, errBuffer);
    }

    private static Fixture fixture(boolean enabled, String input) {
        TrackingOutputStream outBuffer = new TrackingOutputStream();
        TrackingOutputStream errBuffer = new TrackingOutputStream();
        Console console = Console.builder()
                .input(ConsoleInput.create(new ByteArrayInputStream(input.getBytes(UTF_8))))
                .output(ConsoleOutput.create(outBuffer, enabled ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(errBuffer, enabled ? Ansi.ansi() : Ansi.plain()))
                .build();
        return new Fixture(console, outBuffer, errBuffer);
    }

    @FunctionalInterface
    private interface ConsoleOperation {
        boolean run(TerminalControl console);
    }

    private static final class Fixture {
        private final Console console;
        private final TrackingOutputStream outBuffer;
        private final TrackingOutputStream errBuffer;

        private Fixture(Console console,
                        TrackingOutputStream outBuffer,
                        TrackingOutputStream errBuffer) {
            this.console = console;
            this.outBuffer = outBuffer;
            this.errBuffer = errBuffer;
        }
    }

    private static final class TrackingOutputStream extends ByteArrayOutputStream {
        private int flushes;
        private int writes;

        @Override
        public synchronized void write(byte[] bytes, int offset, int length) {
            writes++;
            super.write(bytes, offset, length);
        }

        private int writes() {
            return writes;
        }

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
