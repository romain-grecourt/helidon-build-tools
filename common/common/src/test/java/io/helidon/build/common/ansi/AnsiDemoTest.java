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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.stream.IntStream;

import io.helidon.build.common.console.Console;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Tests {@link AnsiDemo}.
 */
class AnsiDemoTest {

    @Test
    void testStyledTables() {
        assertThat(Ansi.isStyled(output(true)), is(true));
    }

    @Test
    void testPlainTables() {
        assertThat(Ansi.isStyled(output(false)), is(false));
    }

    @Test
    void testAlignedBorders() {
        var plain = output(false);
        assertThat(AnsiEscapes.strip(output(true)), is(plain));

        var lines = plain.lines().filter(line -> !line.isBlank()).toList();
        assertThat(lines.stream().filter(line -> line.startsWith("┌")).count(), is(2L));
        List<Integer> borders = List.of();
        for (var line : lines) {
            var positions = IntStream.range(0, line.length())
                    .filter(index -> "┌┬┐├┼┤└┴┘│".indexOf(line.charAt(index)) >= 0)
                    .boxed()
                    .toList();
            if (line.startsWith("┌")) {
                borders = positions;
                assertThat(borders.size(), is(6));
            }
            assertThat(line, positions, is(borders));
        }
    }

    private static String output(boolean ansi) {
        var bytes = new ByteArrayOutputStream();
        var stream = new PrintStream(bytes, false, UTF_8);
        var console = Console.builder()
                .input(Console.Input.empty())
                .output(stream, ansi ? Ansi.ansi() : Ansi.plain())
                .error(stream, ansi ? Ansi.ansi() : Ansi.plain())
                .build();
        AnsiDemo.run(console);
        return bytes.toString(UTF_8);
    }
}
