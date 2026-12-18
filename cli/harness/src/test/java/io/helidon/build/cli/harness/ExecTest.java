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
package io.helidon.build.cli.harness;

import java.io.OutputStream;

import io.helidon.build.cli.harness.CommandContext.ExitStatus;
import io.helidon.build.cli.harness.CommandModel.KeyValueInfo;
import io.helidon.build.common.Strings;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;

import org.junit.jupiter.api.Test;

import static io.helidon.build.common.FileUtils.readString;
import static io.helidon.build.common.FileUtils.resourceAsPath;
import static io.helidon.build.common.ansi.AnsiEscapes.strip;
import static org.hamcrest.CoreMatchers.equalTo;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.MatcherAssert.assertThat;

/**
 * Test the built-in commands and options.
 */
class ExecTest {

    static final CommandRegistry REGISTRY = new TestCommandRegistry();
    static final String CLI_USAGE = readString(resourceAsPath("/cli-usage.txt", ExecTest.class));
    static final String HELP_CMD_HELP = readString(resourceAsPath("/help-cmd-help.txt", ExecTest.class));
    static final String SIMPLE_CMD_HELP = readString(resourceAsPath("/simple-cmd-help.txt", ExecTest.class));

    private static final Console CONSOLE = Console.global();

    @Test
    void testUsage() {
        assertThat(exec("--help"), is(CLI_USAGE));
        assertThat(exec("help"), is(CLI_USAGE));
        assertThat(exec(), is(CLI_USAGE));
    }

    @Test
    void testHelp() {
        assertThat(exec("help", "--help"), is(HELP_CMD_HELP));
        assertThat(exec("help", "help"), is(HELP_CMD_HELP));
        assertThat(exec("help", "simple"), is(SIMPLE_CMD_HELP));
        assertThat(exec("simple", "--help"), is(SIMPLE_CMD_HELP));
    }

    @Test
    void testStyledHelpKeepsAlignment() {
        var ansi = execRaw(true, "simple", "--help");
        assertThat(Ansi.isStyled(ansi), is(true));
        assertThat(strip(ansi), is(SIMPLE_CMD_HELP));

        var plain = execRaw(false, "simple", "--help");
        assertThat(Ansi.isStyled(plain), is(false));
        assertThat(plain, is(SIMPLE_CMD_HELP));
    }

    @Test
    void testCmd() {
        assertThat(exec("simple"), is("noop\n"));
        assertThat(exec("simple", "--foo"), is("foo\n"));
        assertThat(exec("simple", "--bar"), is("bar\n"));
    }

    @Test
    void testCommonOptions() {
        assertThat(exec("common", "--key", "value"), is("value\n"));
        assertThat(exec("common", "--foo", "--key", "value"), is(equalTo("foo: value\n")));
        var context = new CommandContext(REGISTRY, null, true);
        Console.runWith(Console.quiet(), () -> new CommandRunner(context, new String[]{"common"}).execute());
        assertThat(context.exitAction().status(), is(ExitStatus.FAILURE));
        assertThat(Strings.normalizeNewLines(context.exitAction().message()),
                is("Missing required option: key\nSee 'test-cli common --help'"));
    }

    private static String execRaw(boolean ansi, String... args) {
        var output = ConsoleRecorder.create(Console.builder()
                .output(Console.Output.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .build());
        Console.runWith(output, () -> new CommandRunner(new CommandContext(REGISTRY, null, true), args).execute());
        return Strings.normalizeNewLines(output.stdOut());
    }

    static String exec(String... args) {
        return strip(execRaw(false, args));
    }

    static final class TestCommandRegistry extends CommandRegistry {

        TestCommandRegistry() {
            super("", "test-cli", "A test cli");
            register(new CommandWithCommonOptions());
            register(new SimpleCommand());
        }
    }

    static final class SimpleCommand extends CommandModel {

        private static final FlagInfo FOO = new FlagInfo("foo", "Foo option");
        private static final FlagInfo BAR = new FlagInfo("bar", "Bar option");
        private static final CommandInfo CMD = new CommandInfo("simple", "A simple test command");

        SimpleCommand() {
            super(CMD, FOO, BAR);
        }

        @Override
        public CommandExecution createExecution(CommandParser.Resolver resolver) {
            return (context) -> {
                if (resolver.resolve(FOO)) {
                    CONSOLE.out().renderLine("foo");
                } else if (resolver.resolve(BAR)) {
                    CONSOLE.out().renderLine("bar");
                } else {
                    CONSOLE.out().renderLine("noop");
                }
            };
        }
    }

    static final class CommandWithCommonOptions extends CommandModel {

        private static final CommonOptionsInfo COMMON_OPTIONS = new CommonOptionsInfo();
        private static final FlagInfo FOO = new FlagInfo("foo", "Turn on foo mode");
        private static final CommandInfo CMD = new CommandInfo("common", "A test command with common options");

        CommandWithCommonOptions() {
            super(CMD, COMMON_OPTIONS, FOO);
        }

        @Override
        public CommandExecution createExecution(CommandParser.Resolver resolver) {
            return (context) -> {
                var key = COMMON_OPTIONS.resolve(resolver).key;
                if (resolver.resolve(FOO)) {
                    CONSOLE.out().renderLine("foo: " + key);
                } else {
                    CONSOLE.out().renderLine(key);
                }
            };
        }
    }

    static final class CommonOptions {

        final String key;

        CommonOptions(String key) {
            this.key = key;
        }
    }

    static final class CommonOptionsInfo extends CommandParameters.CommandFragmentInfo<CommonOptions> {

        private static final KeyValueInfo<String> KEY_OPTION = new KeyValueInfo<>(
                String.class,
                "key",
                "key option",
                null,
                true);

        private CommonOptionsInfo() {
            super(CommonOptions.class, KEY_OPTION);
        }

        @Override
        public CommonOptions resolve(CommandParser.Resolver resolver) {
            return new CommonOptions(resolver.resolve(KEY_OPTION));
        }
    }
}
