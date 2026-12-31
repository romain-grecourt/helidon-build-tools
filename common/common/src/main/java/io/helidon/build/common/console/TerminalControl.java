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
import java.io.PrintStream;
import java.util.Objects;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;

/**
 * Screen and cursor operations gated by the selected ANSI mode.
 */
public final class TerminalControl implements Console.Output {
    private static final String EOL = System.lineSeparator();
    private static final String ESC = "\033[";
    private static final String SHOW_CURSOR = ESC + "?25h";
    private static final String HIDE_CURSOR = ESC + "?25l";
    private static final String RESET = ESC + "m";
    private static final Ansi PLAIN_TEXT = Ansi.plain();
    private final Console.Output output;

    private TerminalControl(Console.Output output) {
        this.output = Objects.requireNonNull(output);
    }

    /**
     * Create terminal controls for the given output.
     *
     * @param output terminal output
     * @return terminal controls
     */
    public static TerminalControl create(Console.Output output) {
        return new TerminalControl(output);
    }

    @Override
    public void print(String text) {
        output.print(text);
    }

    @Override
    public void flush() {
        output.flush();
    }

    @Override
    public OutputStream outputStream() {
        return output.outputStream();
    }

    @Override
    public PrintStream printStream() {
        return output.printStream();
    }

    @Override
    public Ansi renderer() {
        return output.renderer();
    }

    /**
     * Clears the screen if ANSI escapes are enabled.
     *
     * @return {@code true} if ANSI escapes are enabled
     */
    public boolean clearScreen() {
        return clearScreen(0);
    }

    /**
     * Clears the screen from the given row if ANSI escapes are enabled.
     *
     * @param startRow The row at which to start clearing.
     * @return {@code true} if ANSI escapes are enabled
     */
    public boolean clearScreen(int startRow) {
        if (AnsiState.enabled()) {
            output.print(ESC + Math.max(1, startRow) + ";1H" + ESC + "2J");
            output.flush();
            return true;
        }
        return false;
    }

    /**
     * Moves the cursor left by the length of the message before printing it.
     *
     * @param message The message.
     * @return {@code true} if ANSI escapes are enabled
     */
    public boolean rewriteLine(String message) {
        return rewriteLine(PLAIN_TEXT.render(message).length(), message);
    }

    /**
     * Moves the cursor before printing the message.
     *
     * @param charsToBackUp The number of characters to move left.
     * @param message       The message.
     * @return {@code true} if ANSI escapes are enabled
     */
    public boolean rewriteLine(int charsToBackUp, String message) {
        if (AnsiState.enabled()) {
            String movement = "";
            if (charsToBackUp > 0) {
                movement = ESC + charsToBackUp + "D";
            } else if (charsToBackUp < 0) {
                movement = ESC + -(long) charsToBackUp + "C";
            }
            output.print(movement + output.renderText(message));
            output.flush();
            return true;
        }
        return false;
    }

    /**
     * Hides the cursor if ANSI escapes are enabled.
     *
     * @return {@code true} if ANSI escapes are enabled
     */
    public boolean hideCursor() {
        return writeControl(HIDE_CURSOR);
    }

    /**
     * Shows the cursor if ANSI escapes are enabled.
     *
     * @return {@code true} if ANSI escapes are enabled
     */
    public boolean showCursor() {
        return writeControl(SHOW_CURSOR);
    }

    /**
     * Resets ANSI state if ANSI escapes are enabled.
     */
    public void reset() {
        if (AnsiState.enabled()) {
            output.print(RESET + EOL);
            output.flush();
        }
    }

    private boolean writeControl(String value) {
        if (AnsiState.enabled()) {
            output.print(value);
            output.flush();
            return true;
        }
        return false;
    }
}
