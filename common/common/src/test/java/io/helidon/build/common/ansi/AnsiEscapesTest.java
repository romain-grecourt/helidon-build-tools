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

/**
 * Tests {@link AnsiEscapes}.
 */
class AnsiEscapesTest {

    @Test
    void testStripControlSequenceIntroducer() {
        assertThat(AnsiEscapes.strip("before\033[1;31mstyled\033[mafter"), is("beforestyledafter"));
        assertThat(AnsiEscapes.strip("before\033[?25lhidden\033[?25hafter"), is("beforehiddenafter"));
    }

    @Test
    void testStripOperatingSystemCommands() {
        assertThat(AnsiEscapes.strip("before\033]0;title\007after"), is("beforeafter"));
        assertThat(AnsiEscapes.strip("before\033]0;title\033\\after"), is("beforeafter"));
    }

    @Test
    void testStripCharacterSetSelection() {
        assertThat(AnsiEscapes.strip("before\033(Bafter"), is("beforeafter"));
        assertThat(AnsiEscapes.strip("before\033)0after"), is("beforeafter"));
    }

    @Test
    void testPreserveUnknownEscapeSequence() {
        assertThat(AnsiEscapes.strip("before\033xafter"), is("before\033xafter"));
    }

    @Test
    void testStripSequenceAfterLongPlainPrefix() {
        String prefix = "x".repeat(2048);
        assertThat(AnsiEscapes.strip(prefix + "\033[31mstyled\033[m"), is(prefix + "styled"));
    }
}
