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

import java.io.ByteArrayOutputStream;
import java.util.function.Predicate;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

class TerminalControlTest {
    @AfterEach
    void resetAnsi() {
        AnsiState.reset();
    }

    @Test
    void testClearScreen() {
        assertOutput(TerminalControl::clearScreen, "\033[1;1H\033[2J");
        assertOutput(terminal -> terminal.clearScreen(7), "\033[7;1H\033[2J");
        assertOutput(terminal -> terminal.clearScreen(-3), "\033[1;1H\033[2J");
    }

    @Test
    void testRewriteLine() {
        assertOutput(terminal -> terminal.rewriteLine("word"), "\033[4Dword");
        assertOutput(terminal -> terminal.rewriteLine("$(red word)"), "\033[4D\033[31mword\033[m");
        assertOutput(terminal -> terminal.rewriteLine(2, "word"), "\033[2Dword");
        assertOutput(terminal -> terminal.rewriteLine(0, "word"), "word");
        assertOutput(terminal -> terminal.rewriteLine(-2, "word"), "\033[2Cword");
        assertOutput(terminal -> terminal.rewriteLine(Integer.MIN_VALUE, "word"), "\033[2147483648Cword");
    }

    @Test
    void testCursorVisibility() {
        assertOutput(TerminalControl::hideCursor, "\033[?25l");
        assertOutput(TerminalControl::showCursor, "\033[?25h");
    }

    @Test
    void testReset() {
        AnsiState.enable();
        var output = new TrackingOutputStream();
        var terminal = TerminalControl.create(Console.Output.create(output, Ansi.ansi()));

        terminal.reset();

        assertThat(output.toString(UTF_8), is("\033[m" + System.lineSeparator()));
        assertThat(output.flushes, is(1));
    }

    @Test
    void testPlainModeSkipsControls() {
        AnsiState.disable();
        var output = new TrackingOutputStream();
        var terminal = TerminalControl.create(Console.Output.create(output, Ansi.ansi()));

        assertThat(terminal.clearScreen(), is(false));
        assertThat(terminal.clearScreen(7), is(false));
        assertThat(terminal.rewriteLine("word"), is(false));
        assertThat(terminal.rewriteLine(-2, "word"), is(false));
        assertThat(terminal.hideCursor(), is(false));
        assertThat(terminal.showCursor(), is(false));
        terminal.reset();

        assertThat(output.toString(UTF_8), is(""));
        assertThat(output.flushes, is(0));
    }

    @Test
    void testFollowsLiveAnsiState() {
        AnsiState.disable();
        var output = new TrackingOutputStream();
        var terminal = TerminalControl.create(Console.Output.create(output, Ansi.ansi()));

        AnsiState.enable();
        assertThat(terminal.hideCursor(), is(true));
        AnsiState.disable();
        assertThat(terminal.showCursor(), is(false));
        AnsiState.enable();
        assertThat(terminal.showCursor(), is(true));

        assertThat(output.toString(UTF_8), is("\033[?25l\033[?25h"));
        assertThat(output.flushes, is(2));
    }

    private static void assertOutput(Predicate<TerminalControl> operation, String expected) {
        AnsiState.enable();
        var output = new TrackingOutputStream();
        var terminal = TerminalControl.create(Console.Output.create(output, Ansi.ansi()));

        assertThat(operation.test(terminal), is(true));
        assertThat(output.toString(UTF_8), is(expected));
        assertThat(output.flushes, is(1));
    }

    private static final class TrackingOutputStream extends ByteArrayOutputStream {
        private int flushes;

        @Override
        public void flush() {
            flushes++;
        }
    }
}
