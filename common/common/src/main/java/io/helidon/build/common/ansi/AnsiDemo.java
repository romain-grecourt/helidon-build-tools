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

import java.util.List;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleOutput;

/**
 * ANSI demo.
 */
public final class AnsiDemo {

    private static final PlainText PLAIN_TEXT = PlainText.get();

    private AnsiDemo() {
    }

    /**
     * Run the demo.
     *
     * @param args ignored
     */
    public static void main(String... args) {
        run(Console.global());
    }

    static void run(Console console) {
        console.out().println();
        printTable(console, colorNames(), false);
        console.out().println();
        printTable(console, backgroundColorNames(), true);
        console.out().println();
        console.flush();
    }

    private static List<String> colorNames() {
        return List.of("red", "yellow", "green", "cyan", "blue", "magenta", "white", "black", "default", "bold", "negative");
    }

    private static List<String> backgroundColorNames() {
        return List.of("bg_red", "bg_yellow", "bg_green", "bg_cyan", "bg_blue", "bg_magenta", "bg_white", "bg_black",
                       "bg_default", "bg_negative");
    }

    private static void printTable(Console console, List<String> names, boolean background) {
        String header = background ? "Background Color" : "Text Color";
        String example = " Example 1234 !@#$% ";
        String rowFormat = "│ %-19s│ %22s │ %22s │ %22s │ %22s │";

        ConsoleOutput out = console.out();
        out.renderLine("┌────────────────────┬──────────────────────┬──────────────────────"
                           + "┬──────────────────────┬──────────────────────┐");
        out.render("│ %-19s│        Plain         │        Italic        │         Bold         "
                           + "│    Italic & Bold     │%n", header);
        out.render("├────────────────────┼──────────────────────┼──────────────────────"
                           + "┼──────────────────────┼──────────────────────┤");

        names.forEach(name -> {
            String textColor = background ? "default" : name;
            String backgroundColor = background ? name : "bg_default";
            String textColorBright = background ? textColor : textColor + "!";
            String backgroundColorBright = background ? backgroundColor + "!" : backgroundColor;

            String plain = style(backgroundColor, textColor, "", example);
            String italic = style(backgroundColor, textColor, "italic", example);
            String bold = style(backgroundColor, textColor, "bold", example);
            String italicBold = style(backgroundColor, textColor, "ITALIC", example);
            String plainBright = style(backgroundColorBright, textColorBright, "", example);
            String italicBright = style(backgroundColorBright, textColorBright, "italic", example);
            String boldBright = style(backgroundColorBright, textColorBright, "bold", example);
            String italicBoldBright = style(backgroundColorBright, textColorBright, "ITALIC", example);

            out.render(rowFormat + "%n", name, pad(plain), pad(italic), pad(bold), pad(italicBold));
            out.render(rowFormat + "%n",
                       name + "!", pad(plainBright), pad(italicBright), pad(boldBright), pad(italicBoldBright));
        });
        out.renderLine("└────────────────────┴──────────────────────┴──────────────────────"
                            + "┴──────────────────────┴──────────────────────┘");
    }

    private static String style(String background, String foreground, String modifier, String example) {
        String modifiers = modifier.isEmpty() ? "" : "," + modifier;
        return "$(" + background + "," + foreground + modifiers + " " + example + ")";
    }

    private static String pad(String value) {
        return " ".repeat(Math.max(0, 22 - PLAIN_TEXT.render(value).length())) + value;
    }
}
