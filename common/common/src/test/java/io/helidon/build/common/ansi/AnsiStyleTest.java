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

import java.io.OutputStream;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleOutput;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Tests {@link AnsiStyle}.
 */
@SuppressWarnings("SpellCheckingInspection")
class AnsiStyleTest {

    private static final Map<AnsiStyle, String> CODES_BY_STYLE = buildCodesByStyle();

    private Console.Binding binding;

    @BeforeEach
    void disableAnsi() {
        binding = Console.bind(Console.builder()
                .build());
    }

    @AfterEach
    void resetAnsi() {
        binding.close();
    }

    @Test
    void testExactBytesAndOrderIgnoreStateTransitions() {
        assertStyles();
        try (Console.Binding ignored = Console.bind(Console.builder()
                .output(ConsoleOutput.create(OutputStream.nullOutputStream(), Ansi.ansi()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), Ansi.ansi()))
                .build())) {
            assertStyles();
        }
        assertStyles();
    }

    private static void assertStyles() {
        assertThat(List.of(AnsiStyle.values()), is(List.copyOf(CODES_BY_STYLE.keySet())));
        CODES_BY_STYLE.forEach((style, code) -> {
            assertThat(style.name(), style.apply("example"),
                    is(code + "example\033[m"));
        });
    }

    private static Map<AnsiStyle, String> buildCodesByStyle() {
        Map<AnsiStyle, String> codes = new LinkedHashMap<>();
        codes.put(AnsiStyle.Default, "\033[39m");
        codes.put(AnsiStyle.Plain, "\033[m");
        codes.put(AnsiStyle.Bold, "\033[1m");
        codes.put(AnsiStyle.Italic, "\033[3m");
        codes.put(AnsiStyle.BoldItalic, "\033[1;3m");
        codes.put(AnsiStyle.Red, "\033[31m");
        codes.put(AnsiStyle.ItalicRed, "\033[3;31m");
        codes.put(AnsiStyle.BrightRed, "\033[91m");
        codes.put(AnsiStyle.BoldRed, "\033[1;31m");
        codes.put(AnsiStyle.BoldItalicRed, "\033[1;3;31m");
        codes.put(AnsiStyle.BoldBrightRed, "\033[1;91m");
        codes.put(AnsiStyle.BoldBrightItalicRed, "\033[1;3;91m");
        codes.put(AnsiStyle.Yellow, "\033[33m");
        codes.put(AnsiStyle.ItalicYellow, "\033[3;33m");
        codes.put(AnsiStyle.BrightYellow, "\033[93m");
        codes.put(AnsiStyle.BoldYellow, "\033[1;33m");
        codes.put(AnsiStyle.BoldItalicYellow, "\033[1;3;33m");
        codes.put(AnsiStyle.BoldBrightYellow, "\033[1;93m");
        codes.put(AnsiStyle.BoldBrightItalicYellow, "\033[1;3;93m");
        codes.put(AnsiStyle.Green, "\033[32m");
        codes.put(AnsiStyle.ItalicGreen, "\033[3;32m");
        codes.put(AnsiStyle.BrightGreen, "\033[92m");
        codes.put(AnsiStyle.BoldGreen, "\033[1;32m");
        codes.put(AnsiStyle.BoldItalicGreen, "\033[1;3;32m");
        codes.put(AnsiStyle.BoldBrightGreen, "\033[1;92m");
        codes.put(AnsiStyle.BoldBrightItalicGreen, "\033[1;3;92m");
        codes.put(AnsiStyle.Cyan, "\033[36m");
        codes.put(AnsiStyle.ItalicCyan, "\033[3;36m");
        codes.put(AnsiStyle.BrightCyan, "\033[96m");
        codes.put(AnsiStyle.BoldCyan, "\033[1;36m");
        codes.put(AnsiStyle.BoldItalicCyan, "\033[1;3;36m");
        codes.put(AnsiStyle.BoldBrightCyan, "\033[1;96m");
        codes.put(AnsiStyle.BoldBrightItalicCyan, "\033[1;3;96m");
        codes.put(AnsiStyle.Blue, "\033[34m");
        codes.put(AnsiStyle.ItalicBlue, "\033[3;34m");
        codes.put(AnsiStyle.BrightBlue, "\033[94m");
        codes.put(AnsiStyle.BoldBlue, "\033[1;34m");
        codes.put(AnsiStyle.BoldItalicBlue, "\033[1;3;34m");
        codes.put(AnsiStyle.BoldBrightBlue, "\033[1;94m");
        codes.put(AnsiStyle.BoldBrightItalicBlue, "\033[1;3;94m");
        codes.put(AnsiStyle.Magenta, "\033[35m");
        codes.put(AnsiStyle.ItalicMagenta, "\033[3;35m");
        codes.put(AnsiStyle.BrightMagenta, "\033[95m");
        codes.put(AnsiStyle.BoldMagenta, "\033[1;35m");
        codes.put(AnsiStyle.BoldItalicMagenta, "\033[1;3;35m");
        codes.put(AnsiStyle.BoldBrightMagenta, "\033[1;95m");
        codes.put(AnsiStyle.BoldBrightItalicMagenta, "\033[1;3;95m");
        return Collections.unmodifiableMap(codes);
    }
}
