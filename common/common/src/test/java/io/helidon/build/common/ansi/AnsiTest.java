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

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests {@link Ansi} encoding.
 */
@SuppressWarnings("SpellCheckingInspection")
class AnsiTest {

    private final Ansi ansi = Ansi.ansi();

    @AfterEach
    void resetAnsi() {
        AnsiState.reset();
    }

    @Test
    void testIndividualCodes() {
        assertRendered("plain", "\033[m");
        assertRendered("bold", "\033[1m");
        assertRendered("faint", "\033[2m");
        assertRendered("italic", "\033[3m");
        assertRendered("underline", "\033[4m");
        assertRendered("blink", "\033[5m");
        assertRendered("negative", "\033[7m");
        assertRendered("conceal", "\033[8m");
        assertRendered("strikethrough", "\033[9m");
    }

    @Test
    void testCombinedCodes() {
        assertThat(ansi.render("$(bold,red,bg_yellow! example)"),
                   is("\033[1;31;103mexample\033[m"));
    }

    @Test
    void testResetOnlyOutput() {
        assertThat(ansi.render("$(bold example)"), is("\033[1mexample\033[m"));
    }

    @Test
    void testNestedResetRestoresParentCodes() {
        assertThat(ansi.render("$(red outer $(bold inner) tail)"),
                   is("\033[31mouter \033[1minner\033[0;31m tail\033[m"));
    }

    @Test
    void testAllRichTextAliases() {
        buildAliases().forEach((name, code) -> {
            String expected = code.isEmpty() ? "example" : code + "example\033[m";
            assertThat(name, ansi.render("$(" + name + " example)"), is(expected));
        });
    }

    @Test
    void testForwardingAndFixedRenderers() {
        String text = "$(red example)";
        String styled = "\033[31mexample\033[m";
        AnsiState.enable();
        Ansi snapshot = Ansi.current();
        Ansi forwarding = Ansi.global();
        assertThat(snapshot, sameInstance(Ansi.ansi()));
        assertThat(forwarding.render(text), is(styled));

        AnsiState.disable();
        assertThat(Ansi.current(), sameInstance(Ansi.plain()));
        assertThat(Ansi.global(), sameInstance(forwarding));
        assertThat(forwarding.render(text), is("example"));
        assertThat(snapshot.render(text), is(styled));
        assertThat(ansi.render("$(RED example)"), is("\033[1;31mexample\033[m"));

        AnsiState.enable();
        assertThat(forwarding.render(text), is(styled));
        assertThat(Ansi.plain().render(text), is("example"));
    }

    private void assertRendered(String style, String code) {
        assertThat(style, ansi.render("$(" + style + " example)"), is(code + "example\033[m"));
    }

    private static Map<String, String> buildAliases() {
        Map<String, String> aliases = new LinkedHashMap<>();
        aliases.put("none", "");
        aliases.put("bg_none", "");
        addColorAliases(aliases, "red", 31, 91, 41, 101);
        addColorAliases(aliases, "yellow", 33, 93, 43, 103);
        addColorAliases(aliases, "green", 32, 92, 42, 102);
        addColorAliases(aliases, "cyan", 36, 96, 46, 106);
        addColorAliases(aliases, "blue", 34, 94, 44, 104);
        addColorAliases(aliases, "magenta", 35, 95, 45, 105);
        addColorAliases(aliases, "white", 37, 97, 47, 107);
        addColorAliases(aliases, "black", 30, 90, 40, 100);
        addColorAliases(aliases, "default", 39, 99, 49, 109);
        addColorAliases(aliases, "negative", 7, 7, 7, 7);

        aliases.put("bold", code(1));
        aliases.put("BOLD", code(1));
        aliases.put("italic", code(3));
        aliases.put("*bold*", code(1, 3));
        aliases.put("_bold_", code(1, 3));
        aliases.put("*BOLD*", code(1, 3));
        aliases.put("_BOLD_", code(1, 3));
        aliases.put("**italic**", code(1, 3));
        aliases.put("__italic__", code(1, 3));
        aliases.put("ITALIC", code(1, 3));
        aliases.put("plain", code(0));
        aliases.put("faint", code(2));
        aliases.put("underline", code(4));
        aliases.put("strikethrough", code(9));
        aliases.put("blink", code(5));
        aliases.put("conceal", code(8));
        return aliases;
    }

    private static void addColorAliases(Map<String, String> aliases,
                                        String lowerName,
                                        int basic,
                                        int bright,
                                        int background,
                                        int brightBackground) {
        String upperName = lowerName.toUpperCase(Locale.ENGLISH);
        aliases.put(lowerName, code(basic));
        aliases.put("*" + lowerName + "*", code(3, basic));
        aliases.put("_" + lowerName + "_", code(3, basic));
        aliases.put("**" + lowerName + "**", code(1, basic));
        aliases.put("__" + lowerName + "__", code(1, basic));
        aliases.put(upperName, code(1, basic));
        aliases.put("**_" + lowerName + "_**", code(1, 3, basic));
        aliases.put("__*" + lowerName + "*__", code(1, 3, basic));
        aliases.put("_" + upperName + "_", code(1, 3, basic));
        aliases.put("*" + upperName + "*", code(1, 3, basic));
        aliases.put(lowerName + "!", code(bright));
        aliases.put("*" + lowerName + "*!", code(bright, 3));
        aliases.put("_" + lowerName + "_!", code(bright, 3));
        aliases.put("**" + lowerName + "**!", code(1, bright));
        aliases.put("__" + lowerName + "__!", code(1, bright));
        aliases.put(upperName + "!", code(1, bright));
        aliases.put("**_" + lowerName + "_**!", code(1, 3, bright));
        aliases.put("__*" + lowerName + "*__!", code(1, 3, bright));
        aliases.put("_" + upperName + "_!", code(1, 3, bright));
        aliases.put("*" + upperName + "*!", code(1, 3, bright));
        aliases.put("bg_" + lowerName, code(background));
        aliases.put("bg_" + lowerName + "!", code(brightBackground));
    }

    private static String code(int... codes) {
        StringBuilder result = new StringBuilder("\033[");
        if (codes.length != 1 || codes[0] != 0) {
            for (int i = 0; i < codes.length; i++) {
                if (i > 0) {
                    result.append(';');
                }
                result.append(codes[i]);
            }
        }
        return result.append('m').toString();
    }
}
