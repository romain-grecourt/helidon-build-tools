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

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests {@link Ansi} rich-text rendering.
 */
@SuppressWarnings("SpellCheckingInspection")
class AnsiRendererTest {

    private final Ansi rt = Ansi.ansi();

    @Test
    void testUnknownStyle() {
        assertThat(rt.render("$(bogus text)"), is("text"));
    }

    @Test
    void testUnknownStyleDoesNotAffectKnownStyles() {
        assertThat(rt.render("$(bogus,red,bold text)"), is("\033[31;1mtext\033[m"));
    }

    @Test
    void testStripRenderedText() {
        String styled = rt.render("$(RED! sample)");
        String stripped = AnsiEscapes.strip(styled);
        assertThat(Ansi.isStyled(styled), is(true));
        assertThat(Ansi.isStyled(stripped), is(false));
        assertThat(stripped, is("sample"));
    }

    @Test
    void testPercentIsOrdinaryText() {
        assertThat(rt.render("$(red 100%) %s"), is("\033[31m100%\033[m %s"));
    }

    @Test
    void testUnstyledTextIsReturnedUnchanged() {
        String text = "plain";
        assertThat(rt.render(text), sameInstance(text));
    }

    @Test
    void testUnclosed() {
        assertThat(rt.render("$(red text"), is("$(red text"));
    }

    @Test
    void testMalformed() {
        assertThat(rt.render("$(red)"), is("$(red)"));
    }

    @Test
    void testEmphasisRender() {
        assertThat(rt.render("$(plain,bold PLAIN BOLD)"), is("\033[0;1mPLAIN BOLD\033[m"));
        assertThat(rt.render("$(faint,bold FAINT BOLD)"), is("\033[2;1mFAINT BOLD\033[m"));
        assertThat(rt.render("$(italic,bold ITALIC BOLD)"), is("\033[3;1mITALIC BOLD\033[m"));
        assertThat(rt.render("$(underline,bold UNDERLINE BOLD)"), is("\033[4;1mUNDERLINE BOLD\033[m"));
        assertThat(rt.render("$(blink,bold BLINK BOLD)"), is("\033[5;1mBLINK BOLD\033[m"));
        assertThat(rt.render("$(negative,bold NEGATIVE BOLD)"), is("\033[7;1mNEGATIVE BOLD\033[m"));
        assertThat(rt.render("$(conceal,bold CONCEAL BOLD)"), is("\033[8;1mCONCEAL BOLD\033[m"));
        assertThat(rt.render("$(blue,bold BLUE BOLD)"), is("\033[34;1mBLUE BOLD\033[m"));
    }

    @Test
    void testEscaped() {
        assertThat(rt.render("$(cyan (CYAN\\))"), is("\033[36m(CYAN)\033[m"));
        assertThat(rt.render("prefix $(cyan (CYAN\\)\\)\\)) suffix"), is("prefix \033[36m(CYAN)))\033[m suffix"));
    }

    @Test
    void testMixed() {
        assertThat(rt.render("This is $(RED BOLD RED) text, and this is $(cyan CYAN) text."),
                is("This is \033[1;31mBOLD RED\033[m text, and this is \033[36mCYAN\033[m text."));
    }

    @Test
    void testExample1() {
        assertThat(rt.render("This is a bold $(bold example)."), is("This is a bold \033[1mexample\033[m."));
    }

    @Test
    void testExample2() {
        assertThat(rt.render("This is a red $(red example containing an escaped \\) close paren)."),
                is("This is a red \033[31mexample containing an escaped ) close paren\033[m."));
    }

    @Test
    void testExample3() {
        assertThat(rt.render("This is a bright bold cyan $(CYAN! example)."),
                is("This is a bright bold cyan \033[1;96mexample\033[m."));
    }

    @Test
    void testExample4() {
        assertThat(rt.render("This is a bright green background $(bg_green! example)."),
                is("This is a bright green background \033[102mexample\033[m."));
    }

    @Test
    void testExample5() {
        assertThat(rt.render("This is a bold blue underlined $(BLUE,underline example)."),
                is("This is a bold blue underlined \033[1;34;4mexample\033[m."));
    }

    @Test
    void testExample6() {
        assertThat(rt.render("This is a bold red $(RED,bg_yellow! example) on a bright yellow background."),
                is("This is a bold red \033[1;31;103mexample\033[m on a bright yellow background."));
    }

    @Test
    void testStylesComposeInOriginalOrder() {
        assertThat(rt.render("$(bg_yellow!,red,italic,bold example)"), is("\033[103;31;3;1mexample\033[m"));
    }

    @Test
    void testNestedColorsOneLevel() {
        assertThat(rt.render("a$(red b$(blue c)d)e"), is("a\033[31mb\033[34mc\033[0;31md\033[me"));
    }

    @Test
    void testNestedMixedTwoLevels() {
        assertThat(rt.render("|1|$(red 2|$(italic 3|$(CYAN! 4)|5)|6)|7|"),
                is("|1|\033[31m2|\033[3m3|\033[1;96m4\033[0;31;3m|5\033[0;31m|6\033[m|7|"));
    }
}
