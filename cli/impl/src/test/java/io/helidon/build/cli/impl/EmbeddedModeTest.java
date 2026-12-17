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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.stream.Collectors;

import io.helidon.build.cli.harness.CommandRunner;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleOutput;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static io.helidon.build.cli.impl.TestUtils.equalToIgnoringStyle;
import static io.helidon.build.cli.impl.TestUtils.isNotStyled;
import static io.helidon.build.cli.impl.TestUtils.isStyled;
import static java.nio.charset.StandardCharsets.UTF_8;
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
    void testValidCommand() {
        List<String> output = execute(true, "version").outLines();
        assertThat(output, is(not(empty())));
        assertThat(output.get(0), isStyled());
        assertThat(output, hasItems(
                containsString("build."),
                containsString("build."),
                containsString("build.")));
    }

    @Test
    void testValidCommandWithAnsiDisabled() {
        TestConsole output = execute(false, "version");
        assertThat(output.outLines(), is(not(empty())));
        assertThat(output.out(), isNotStyled());
    }

    @Test
    void testPlainOptionOverridesInjectedConsoleForThisInvocation() {
        TestConsole output = execute(true, "version", "--plain");
        assertThat(output.out(), isNotStyled());
        assertThat(output.console.out().renderText("$(red fixed)"), isStyled());
        assertThat(AnsiState.enabled(), is(false));
    }

    @Test
    void testUnknownCommand() {
        TestConsole output = new TestConsole(true);
        Error e = assertThrows(Error.class, () -> execute(output, "foo"));

        assertThat(e.getMessage(), isNotStyled());
        assertThat(e.getMessage(), startsWith("'foo' is not a valid command."));
        assertThat(output.errLines(), contains(
                allOf(isStyled(), equalToIgnoringStyle("error: 'foo' is not a valid command.")),
                allOf(isStyled(), equalToIgnoringStyle("See 'helidon --help' for more information"))));
    }

    @Test
    void testInvalidCommand() {
        TestConsole output = new TestConsole(true);
        Error e = assertThrows(Error.class, () -> execute(output, "*"));

        assertThat(e.getMessage(), isNotStyled());
        assertThat(e.getMessage(), is("Invalid command name: *"));
        assertThat(output.errLines(), contains(allOf(isStyled(), equalToIgnoringStyle("error: Invalid command name: *"))));
    }

    @Test
    void testStyledExceptionThrown() {
        TestConsole output = new TestConsole(true);
        Error e = assertThrows(Error.class,
                () -> execute(output, "init", "--version", "99.99", "--url", "file:///jabberwocky"));

        assertThat(e.getMessage(), isNotStyled());
        assertThat(e.getMessage(), is("Helidon version 99.99 not found."));
        List<String> errorLines = output.outLines();
        assertThat(errorLines, is(not(empty())));
        assertThat(errorLines.get(errorLines.size() - 1),
                allOf(isStyled(), equalToIgnoringStyle("Helidon version 99.99 not found.")));
    }

    @Test
    void testStyledExceptionThrownWithAnsiDisabled() {
        TestConsole output = new TestConsole(false);
        Error e = assertThrows(Error.class,
                () -> execute(output, "init", "--version", "99.99", "--url", "file:///jabberwocky"));

        assertThat(e.getMessage(), isNotStyled());
        assertThat(e.getMessage(), is("Helidon version 99.99 not found."));
        assertThat(output.err(), isNotStyled());
    }

    @Test
    void testFormatStringInProperties() {
        try {
            System.setProperty("format", "%s");

            List<String> output = execute(false, "info", "--verbose").outLines();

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

    private static TestConsole execute(boolean ansi, String... args) {
        TestConsole output = new TestConsole(ansi);
        execute(output, args);
        return output;
    }

    private static void execute(TestConsole output, String... args) {
        CommandRunner.builder()
                .args(args)
                .optionLookup(Config.userConfig()::property)
                .cliClass(Helidon.class)
                .embedded(true)
                .console(output.console)
                .build()
                .initProxy()
                .execute()
                .runExitAction();
    }

    private static final class TestConsole {

        private final ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        private final ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        private final Console console;

        private TestConsole(boolean ansi) {
            if (ansi) {
                AnsiState.enable();
            } else {
                AnsiState.disable();
            }
            console = Console.builder()
                    .input(ConsoleInput.empty())
                    .output(ConsoleOutput.create(new PrintStream(stdout, false, UTF_8), ansi ? Ansi.ansi() : Ansi.plain()))
                    .error(ConsoleOutput.create(new PrintStream(stderr, false, UTF_8), ansi ? Ansi.ansi() : Ansi.plain()))
                    .build();
        }

        private String out() {
            return stdout.toString(UTF_8);
        }

        private String err() {
            return stderr.toString(UTF_8);
        }

        private List<String> outLines() {
            return lines(out());
        }

        private List<String> errLines() {
            return lines(err());
        }

        private static List<String> lines(String output) {
            return output.lines().filter(line -> !line.isEmpty()).collect(Collectors.toList());
        }
    }
}
