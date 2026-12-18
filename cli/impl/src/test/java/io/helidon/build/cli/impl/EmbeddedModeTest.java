/*
 * Copyright (c) 2022, 2026 Oracle and/or its affiliates.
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
package io.helidon.build.cli.impl;

import java.io.OutputStream;
import java.util.List;
import java.util.stream.Collectors;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static io.helidon.build.cli.impl.TestUtils.equalToIgnoringStyle;
import static io.helidon.build.cli.impl.TestUtils.isNotStyled;
import static io.helidon.build.cli.impl.TestUtils.isStyled;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit test for embedded mode.
 */
@SuppressWarnings("unchecked")
class EmbeddedModeTest {

    @Test
    void testStyledVersionOutput() {
        var output = execute(true, "version").stdOut();
        assertThat(output, allOf(isStyled(), containsString("build.")));
    }

    @Test
    void testPlainVersionOutput() {
        var output = execute(false, "version").stdOut();
        assertThat(output, allOf(isNotStyled(), containsString("build.")));
    }

    @Test
    void testPlainFlag() {
        var output = execute(true, "version", "--plain");
        assertThat(output.stdOut(), allOf(isNotStyled(), containsString("build.")));
    }

    @Test
    void testUnknownCommand() {
        var output = recorder(true);
        var e = assertThrows(Error.class, () -> execute(output, "foo"));

        assertThat(e.getMessage(), isNotStyled());
        assertThat(e.getMessage(), startsWith("'foo' is not a valid command."));
        assertThat(lines(output.stdErr()), contains(
                allOf(isStyled(), equalToIgnoringStyle("error: 'foo' is not a valid command.")),
                allOf(isStyled(), equalToIgnoringStyle("See 'helidon --help' for more information"))));
    }

    @Test
    void testInvalidCommand() {
        var output = recorder(true);
        var e = assertThrows(Error.class, () -> execute(output, "*"));

        assertThat(e.getMessage(), isNotStyled());
        assertThat(e.getMessage(), is("Invalid command name: *"));
        assertThat(lines(output.stdErr()), contains(allOf(isStyled(), equalToIgnoringStyle("error: Invalid command name: *"))));
    }

    @Test
    void testStyledErrorOutput() {
        var output = recorder(true);
        var e = assertThrows(Error.class,
                () -> execute(output, "init", "--version", "99.99", "--url", "file:///jabberwocky"));

        assertThat(e.getMessage(), isNotStyled());
        assertThat(e.getMessage(), is("Helidon version 99.99 not found."));
        var errorLines = lines(output.stdOut());
        assertThat(errorLines, is(not(empty())));
        assertThat(errorLines.get(errorLines.size() - 1),
                allOf(isStyled(), equalToIgnoringStyle("Helidon version 99.99 not found.")));
    }

    @Test
    void testPlainErrorOutput() {
        var output = recorder(false);
        var e = assertThrows(Error.class,
                () -> execute(output, "init", "--version", "99.99", "--url", "file:///jabberwocky"));

        assertThat(e.getMessage(), isNotStyled());
        assertThat(e.getMessage(), is("Helidon version 99.99 not found."));
        assertThat(output.stdOut(), allOf(isNotStyled(), containsString("Helidon version 99.99 not found.")));
    }

    @Test
    void testFormatStringInProperties() {
        try {
            System.setProperty("format", "%s");

            var output = lines(execute(false, "info", "--verbose").stdOut());

            assertThat(output, hasItems(
                    allOf(containsString("%s"), containsString("format"), containsString("formatEnv")),
                    allOf(containsString("%s"), containsString("format"), containsString("formatEnv"))));
        } finally {
            System.clearProperty("format");
        }
    }

    @AfterEach
    void restoreAnsiPolicy() {
        AnsiState.reset();
    }

    private static ConsoleRecorder execute(boolean ansi, String... args) {
        var output = recorder(ansi);
        execute(output, args);
        return output;
    }

    private static void execute(ConsoleRecorder output, String... args) {
        Console.runWith(output, () -> Helidon.execute(args));
    }

    private static ConsoleRecorder recorder(boolean ansi) {
        if (ansi) {
            AnsiState.enable();
        } else {
            AnsiState.disable();
        }
        return ConsoleRecorder.create(Console.builder()
                .output(Console.Output.create(OutputStream.nullOutputStream(), Ansi.global()))
                .error(Console.Output.create(OutputStream.nullOutputStream(), Ansi.global()))
                .build());
    }

    private static List<String> lines(String output) {
        return output.lines().filter(line -> !line.isEmpty()).collect(Collectors.toList());
    }
}
