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

import java.util.FormatFlagsConversionMismatchException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests {@link Ansi}.
 */
@SuppressWarnings("SpellCheckingInspection")
class AnsiTest {

    private final Ansi ansi = Ansi.ansi();
    private final Ansi plain = Ansi.plain();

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
    void testNestedResetRestoresParent() {
        assertThat(ansi.render("$(red outer $(bold inner) tail)"),
                   is("\033[31mouter \033[1minner\033[0;31m tail\033[m"));
    }

    @Test
    void testAllRichTextAliases() {
        for (var entry : buildAliases().entrySet()) {
            String name = entry.getKey();
            String code = entry.getValue();
            var expected = code.isEmpty() ? "example" : code + "example\033[m";
            assertThat(name, ansi.render("$(" + name + " example)"), is(expected));
        }
    }

    @Test
    void testLiveAndFixedRenderers() {
        var text = "$(red example)";
        var styled = "\033[31mexample\033[m";
        AnsiState.enable();
        var snapshot = Ansi.current();
        var forwarding = Ansi.global();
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

    @Test
    void testPlainRendering() {
        assertThat(plain.render("This is $(red plain) text"), is("This is plain text"));
        assertThat(plain.render("a$(red b$(blue c)d)e"), is("abcde"));
    }

    @Test
    void testUnknownStyles() {
        assertThat(plain.render("$(bogus text)"), is("text"));
        assertThat(ansi.render("$(bogus text)"), is("text"));
        assertThat(ansi.render("$(bogus,red,bold text)"), is("\033[31;1mtext\033[m"));
    }

    @Test
    void testDetectsStyledText() {
        var text = "$(RED! sample)";
        assertThat(Ansi.isStyled(ansi.render(text)), is(true));
        assertThat(Ansi.isStyled(plain.render(text)), is(false));
    }

    @Test
    void testEscapedClosingParen() {
        assertThat(plain.render("$(cyan (CYAN\\))"), is("(CYAN)"));
        assertThat(ansi.render("$(cyan (CYAN\\))"), is("\033[36m(CYAN)\033[m"));
        assertThat(ansi.render("prefix $(cyan (CYAN\\)\\)\\)) suffix"), is("prefix \033[36m(CYAN)))\033[m suffix"));
        assertThat(ansi.render("This is a red $(red example containing an escaped \\) close paren)."),
                   is("This is a red \033[31mexample containing an escaped ) close paren\033[m."));
    }

    @Test
    void testEscapesLiteralSpanContent() {
        String text = "/tmp/app(test)/$(blue literal)/\\folder\\";
        String markup = "$(cyan " + Ansi.escape(text) + ")";
        assertThat(plain.render(markup), is(text));
        assertThat(ansi.render(markup), is("\033[36m" + text + "\033[m"));
    }

    @Test
    void testFormatsStringArgumentsAsLiteralText() {
        String text = "/tmp/app(test)/$(blue literal)/\\folder\\/100%";
        String markup = Ansi.format("%s $(red %s)", text, text);

        assertThat(plain.render(markup), is(text + " " + text));
        assertThat(ansi.render(markup), is(text + " \033[31m" + text + "\033[m"));
    }

    @Test
    void testUsesJavaFormatRules() {
        String text = "a)b)$(blue literal)";
        String format = "%2$04d|%1$-9.4S|%<h|%%";

        assertThat(plain.render(Ansi.format(format, text, 3)), is(String.format(format, text, 3)));
        assertThrows(FormatFlagsConversionMismatchException.class, () -> Ansi.format("%#s", text));
    }

    @Test
    void testEscapesBetweenNestedSpans() {
        String text = "$(red $(blue first) raw\\) \\\\ $(italic second))";
        assertThat(plain.render(text), is("first raw) \\ second"));
        assertThat(ansi.render(text), is("\033[31m\033[34mfirst\033[0;31m raw) \\ \033[3msecond\033[0;31m\033[m"));
    }

    @Test
    void testMalformedInput() {
        assertThat(plain.render("$(red text"), is("$(red text"));
        assertThat(ansi.render("$(red text"), is("$(red text"));
        assertThat(plain.render("$(red)"), is("$(red)"));
        assertThat(ansi.render("$(red)"), is("$(red)"));
        assertThat(ansi.render("$(red unclosed $(blue nested)"), is("$(red unclosed $(blue nested)"));
    }

    @Test
    void testPreservesLiteralText() {
        assertThat(plain.render("$(red 100%) %s"), is("100% %s"));
        assertThat(ansi.render("$(red 100%) %s"), is("\033[31m100%\033[m %s"));
        assertThat(plain.render("\033[31mred\033[m"), is("\033[31mred\033[m"));
        assertThat(plain.render("\\\\server\\path $(red styled)"), is("\\\\server\\path styled"));
    }

    @Test
    void testUnstyledText() {
        var text = "plain";
        assertThat(plain.render(text), sameInstance(text));
        assertThat(ansi.render(text), sameInstance(text));
    }

    @Test
    void testEmphasisRender() {
        assertThat(ansi.render("$(plain,bold PLAIN BOLD)"), is("\033[0;1mPLAIN BOLD\033[m"));
        assertThat(ansi.render("$(faint,bold FAINT BOLD)"), is("\033[2;1mFAINT BOLD\033[m"));
        assertThat(ansi.render("$(italic,bold ITALIC BOLD)"), is("\033[3;1mITALIC BOLD\033[m"));
        assertThat(ansi.render("$(underline,bold UNDERLINE BOLD)"), is("\033[4;1mUNDERLINE BOLD\033[m"));
        assertThat(ansi.render("$(blink,bold BLINK BOLD)"), is("\033[5;1mBLINK BOLD\033[m"));
        assertThat(ansi.render("$(negative,bold NEGATIVE BOLD)"), is("\033[7;1mNEGATIVE BOLD\033[m"));
        assertThat(ansi.render("$(conceal,bold CONCEAL BOLD)"), is("\033[8;1mCONCEAL BOLD\033[m"));
        assertThat(ansi.render("$(blue,bold BLUE BOLD)"), is("\033[34;1mBLUE BOLD\033[m"));
    }

    @Test
    void testMixed() {
        assertThat(ansi.render("This is $(RED BOLD RED) text, and this is $(cyan CYAN) text."),
                   is("This is \033[1;31mBOLD RED\033[m text, and this is \033[36mCYAN\033[m text."));
    }

    @Test
    void testRendersBold() {
        assertThat(ansi.render("This is a bold $(bold example)."), is("This is a bold \033[1mexample\033[m."));
    }

    @Test
    void testBrightBoldColor() {
        assertThat(ansi.render("This is a bright bold cyan $(CYAN! example)."),
                   is("This is a bright bold cyan \033[1;96mexample\033[m."));
    }

    @Test
    void testBrightBackground() {
        assertThat(ansi.render("This is a bright green background $(bg_green! example)."),
                   is("This is a bright green background \033[102mexample\033[m."));
    }

    @Test
    void testCombinesColorAndUnderline() {
        assertThat(ansi.render("This is a bold blue underlined $(BLUE,underline example)."),
                   is("This is a bold blue underlined \033[1;34;4mexample\033[m."));
    }

    @Test
    void testCombinesForegroundAndBackground() {
        assertThat(ansi.render("This is a bold red $(RED,bg_yellow! example) on a bright yellow background."),
                   is("This is a bold red \033[1;31;103mexample\033[m on a bright yellow background."));
    }

    @Test
    void testKeepsStyleOrder() {
        assertThat(ansi.render("$(bg_yellow!,red,italic,bold example)"), is("\033[103;31;3;1mexample\033[m"));
    }

    @Test
    void testNestedColors() {
        assertThat(ansi.render("a$(red b$(blue c)d)e"), is("a\033[31mb\033[34mc\033[0;31md\033[me"));
    }

    @Test
    void testNestedMixedStyles() {
        assertThat(ansi.render("|1|$(red 2|$(italic 3|$(CYAN! 4)|5)|6)|7|"),
                   is("|1|\033[31m2|\033[3m3|\033[1;96m4\033[0;31;3m|5\033[0;31m|6\033[m|7|"));
    }

    private void assertRendered(String style, String code) {
        assertThat(style, ansi.render("$(" + style + " example)"), is(code + "example\033[m"));
    }

    private static Map<String, String> buildAliases() {
        var aliases = new LinkedHashMap<String, String>();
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
        var upperName = lowerName.toUpperCase(Locale.ENGLISH);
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
        var result = new StringBuilder("\033[");
        if (codes.length != 1 || codes[0] != 0) {
            for (var i = 0; i < codes.length; i++) {
                if (i > 0) {
                    result.append(';');
                }
                result.append(codes[i]);
            }
        }
        return result.append('m').toString();
    }
}
