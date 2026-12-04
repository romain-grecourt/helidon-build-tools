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

import java.io.PrintStream;
import java.util.Objects;

import io.helidon.build.common.ansi.PlainText;

/**
 * Screen and cursor operations gated by the supplied console's current mode.
 */
public final class TerminalControl {
    private static final String EOL = System.lineSeparator();
    private static final String ESC = "\033[";
    private static final String SHOW_CURSOR = ESC + "?25h";
    private static final String HIDE_CURSOR = ESC + "?25l";
    private static final String RESET = ESC + "m";
    private static final PlainText PLAIN_TEXT = PlainText.get();
    private final Console console;
    private final PrintStream out;

    /**
     * Create terminal controls.
     *
     * @param console console used for policy and output
     */
    public TerminalControl(Console console) {
        this.console = Objects.requireNonNull(console);
        this.out = console.out().raw();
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
        if (console.ansi()) {
            out.print(ESC + Math.max(1, startRow) + ";1H" + ESC + "2J");
            out.flush();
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
        if (console.ansi()) {
            String movement = "";
            if (charsToBackUp > 0) {
                movement = ESC + charsToBackUp + "D";
            } else if (charsToBackUp < 0) {
                movement = ESC + -(long) charsToBackUp + "C";
            }
            out.print(movement + console.render(message));
            out.flush();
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
        if (console.ansi()) {
            out.print(RESET + EOL);
            out.flush();
        }
    }

    private boolean writeControl(String value) {
        if (console.ansi()) {
            out.print(value);
            out.flush();
            return true;
        }
        return false;
    }
}
