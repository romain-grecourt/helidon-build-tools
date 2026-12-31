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
package io.helidon.build.common.ansi;

import java.util.ArrayList;
import java.util.List;

import io.helidon.build.common.console.Console;

/**
 * ANSI demo.
 */
public final class AnsiDemo {
    private static final String SAMPLE_TEXT = " Example 1234 !@#$% ";

    /**
     * Run the demo.
     *
     * @param args ignored
     */
    public static void main(String... args) {
        run(Console.global());
    }

    static void run(Console console) {
        var foreground = new ArrayList<ColorRow>();
        for (var color : List.of("red", "yellow", "green", "cyan", "blue", "magenta",
                "white", "black", "default", "bold", "negative")) {
            foreground.add(new ColorRow(color, "bg_default", color));
            foreground.add(new ColorRow(color + "!", "bg_default", color + "!"));
        }

        var background = new ArrayList<ColorRow>();
        for (var color : List.of("bg_red", "bg_yellow", "bg_green", "bg_cyan", "bg_blue",
                "bg_magenta", "bg_white", "bg_black", "bg_default", "bg_negative")) {
            background.add(new ColorRow(color, color, "default"));
            background.add(new ColorRow(color + "!", color + "!", "default"));
        }

        var out = console.out();
        out.println();
        out.renderLine(colorTable("Text Color", foreground));
        out.println();
        out.renderLine(colorTable("Background Color", background));
        out.println();
        console.flush();
    }

    static String colorTable(String heading, List<ColorRow> rows) {
        return AnsiTable.<ColorRow>create()
                .column(heading, ColorRow::name)
                .column("Plain", row -> SAMPLE_TEXT, col -> col
                        .styles(row -> List.of(row.background(), row.foreground()))
                        .alignRight()
                        .headAlignCenter())
                .column("Italic", row -> SAMPLE_TEXT, col -> col
                        .styles(row -> List.of(row.background(), row.foreground(), "italic"))
                        .alignRight()
                        .headAlignCenter())
                .column("Bold", row -> SAMPLE_TEXT, col -> col
                        .styles(row -> List.of(row.background(), row.foreground(), "bold"))
                        .alignRight()
                        .headAlignCenter())
                .column("Italic & Bold", row -> SAMPLE_TEXT, col -> col
                        .styles(row -> List.of(row.background(), row.foreground(), "bold", "italic"))
                        .alignRight()
                        .headAlignCenter())
                .boxed()
                .format(rows);
    }

    record ColorRow(String name, String background, String foreground) {
    }
}
