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

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleOutput;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Tests {@link AnsiDemo}.
 */
class AnsiDemoTest {

    @Test
    void testSummaryTablesWithAnsiEnabled() {
        assertThat(Ansi.isStyled(output(true)), is(true));
    }

    @Test
    void testSummaryTablesWithAnsiDisabled() {
        assertThat(Ansi.isStyled(output(false)), is(false));
    }

    private static String output(boolean ansi) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream stream = new PrintStream(bytes, false, UTF_8);
        Console console = Console.builder()
                .input(ConsoleInput.empty())
                .output(ConsoleOutput.create(stream, ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(stream, ansi ? Ansi.ansi() : Ansi.plain()))
                .build();
        AnsiDemo.run(console);
        return bytes.toString(UTF_8);
    }
}
