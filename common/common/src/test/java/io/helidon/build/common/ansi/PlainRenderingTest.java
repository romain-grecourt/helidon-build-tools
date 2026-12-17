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

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests plain rich-text rendering.
 */
class PlainRenderingTest {

    private final Ansi rt = Ansi.plain();

    @Test
    void testRendering() {
        assertThat(rt.render("This is $(red plain) text"), is("This is plain text"));
        assertThat(rt.render("a$(red b$(blue c)d)e"), is("abcde"));
        assertThat(rt.render("$(bogus text)"), is("text"));
    }

    @Test
    void testEscapingAndMalformedInput() {
        assertThat(rt.render("$(cyan (CYAN\\))"), is("(CYAN)"));
        assertThat(rt.render("$(red text"), is("$(red text"));
        assertThat(rt.render("$(red)"), is("$(red)"));
    }

    @Test
    void testPercentAndExistingAnsiAreOrdinaryText() {
        assertThat(rt.render("$(red 100%) %s"), is("100% %s"));
        assertThat(rt.render("\033[31mred\033[m"), is("\033[31mred\033[m"));
    }

    @Test
    void testUnstyledTextIsReturnedUnchanged() {
        String text = "plain";
        assertThat(rt.render(text), sameInstance(text));
        assertThat(Ansi.ansi().render(text), sameInstance(text));
    }

    @Test
    void testConfiguredRenderingFallsBackToPlainText() {
        assertThat(rt.render("$(red plain)"), is("plain"));
    }
}
