/*
 * Copyright (c) 2020, 2026 Oracle and/or its affiliates.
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
package io.helidon.build.common.ansi;

import java.util.function.Function;

/**
 * Named ANSI styles.
 */
public enum AnsiStyle implements Function<Object, String> {

    /**
     * Default foreground color.
     */
    Default(39),
    /**
     * Reset all styles.
     */
    Plain(0),
    /**
     * Bold.
     */
    Bold(1),
    /**
     * Italic.
     */
    Italic(3),
    /**
     * Bold italic.
     */
    BoldItalic(1, 3),
    /**
     * Red.
     */
    Red(31),
    /**
     * Italic red.
     */
    ItalicRed(3, 31),
    /**
     * Bright red.
     */
    BrightRed(91),
    /**
     * Bold red.
     */
    BoldRed(1, 31),
    /**
     * Bold italic red.
     */
    BoldItalicRed(1, 3, 31),
    /**
     * Bold bright red.
     */
    BoldBrightRed(1, 91),
    /**
     * Bold bright italic red.
     */
    BoldBrightItalicRed(1, 3, 91),
    /**
     * Yellow.
     */
    Yellow(33),
    /**
     * Italic yellow.
     */
    ItalicYellow(3, 33),
    /**
     * Bright yellow.
     */
    BrightYellow(93),
    /**
     * Bold yellow.
     */
    BoldYellow(1, 33),
    /**
     * Bold italic yellow.
     */
    BoldItalicYellow(1, 3, 33),
    /**
     * Bold bright yellow.
     */
    BoldBrightYellow(1, 93),
    /**
     * Bold bright italic yellow.
     */
    BoldBrightItalicYellow(1, 3, 93),
    /**
     * Green.
     */
    Green(32),
    /**
     * Italic green.
     */
    ItalicGreen(3, 32),
    /**
     * Bright green.
     */
    BrightGreen(92),
    /**
     * Bold green.
     */
    BoldGreen(1, 32),
    /**
     * Bold italic green.
     */
    BoldItalicGreen(1, 3, 32),
    /**
     * Bold bright green.
     */
    BoldBrightGreen(1, 92),
    /**
     * Bold bright italic green.
     */
    BoldBrightItalicGreen(1, 3, 92),
    /**
     * Cyan.
     */
    Cyan(36),
    /**
     * Italic cyan.
     */
    ItalicCyan(3, 36),
    /**
     * Bright cyan.
     */
    BrightCyan(96),
    /**
     * Bold cyan.
     */
    BoldCyan(1, 36),
    /**
     * Bold italic cyan.
     */
    BoldItalicCyan(1, 3, 36),
    /**
     * Bold bright cyan.
     */
    BoldBrightCyan(1, 96),
    /**
     * Bold bright italic cyan.
     */
    BoldBrightItalicCyan(1, 3, 96),
    /**
     * Blue.
     */
    Blue(34),
    /**
     * Italic blue.
     */
    ItalicBlue(3, 34),
    /**
     * Bright blue.
     */
    BrightBlue(94),
    /**
     * Bold blue.
     */
    BoldBlue(1, 34),
    /**
     * Bold italic blue.
     */
    BoldItalicBlue(1, 3, 34),
    /**
     * Bold bright blue.
     */
    BoldBrightBlue(1, 94),
    /**
     * Bold bright italic blue.
     */
    BoldBrightItalicBlue(1, 3, 94),
    /**
     * Magenta.
     */
    Magenta(35),
    /**
     * Italic magenta.
     */
    ItalicMagenta(3, 35),
    /**
     * Bright magenta.
     */
    BrightMagenta(95),
    /**
     * Bold magenta.
     */
    BoldMagenta(1, 35),
    /**
     * Bold italic magenta.
     */
    BoldItalicMagenta(1, 3, 35),
    /**
     * Bold bright magenta.
     */
    BoldBrightMagenta(1, 95),
    /**
     * Bold bright italic magenta.
     */
    BoldBrightItalicMagenta(1, 3, 95);

    private final int[] codes;

    AnsiStyle(int... codes) {
        this.codes = codes;
    }

    /**
     * Apply this style to the string representation of the value.
     *
     * @param value value to style, or {@code null} to style the literal string {@code "null"}
     * @return value with ANSI escape sequences
     */
    @Override
    public String apply(Object value) {
        AnsiRenderer renderer = new AnsiRenderer();
        renderer.append(codes);
        renderer.append(String.valueOf(value));
        renderer.reset();
        return renderer.render();
    }
}
