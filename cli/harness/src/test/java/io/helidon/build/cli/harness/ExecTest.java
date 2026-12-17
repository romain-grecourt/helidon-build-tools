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

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import io.helidon.build.cli.harness.CommandContext.ExitStatus;
import io.helidon.build.cli.harness.CommandModel.KeyValueInfo;
import io.helidon.build.common.Strings;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleOutput;

import org.junit.jupiter.api.Test;

import static io.helidon.build.common.FileUtils.readString;
import static io.helidon.build.common.FileUtils.resourceAsPath;
import static io.helidon.build.common.ansi.AnsiEscapes.strip;
import static java.nio.charset.StandardCharsets.UTF_8;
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
    void testHelpAlignmentFollowsAnsiConfiguration() {
        String ansi = execRaw(execution(true), "simple", "--help");
        assertThat(Ansi.isStyled(ansi), is(true));
        assertThat(strip(ansi), is(SIMPLE_CMD_HELP));

        String plain = execRaw(execution(false), "simple", "--help");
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
        TestExecution execution = execution(false);
        exec(execution, "common");
        CommandContext context = execution.context;
        assertThat(context.exitAction().status(), is(ExitStatus.FAILURE));
        assertThat(Strings.normalizeNewLines(context.exitAction().message()),
                is("Missing required option: key\nSee 'test-cli common --help'"));
    }

    private static TestExecution execution(boolean ansi) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        Console console = Console.builder()
                .input(ConsoleInput.empty())
                .output(ConsoleOutput.create(new PrintStream(out, false, UTF_8), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(new PrintStream(err, false, UTF_8), ansi ? Ansi.ansi() : Ansi.plain()))
                .build();
        return new TestExecution(new CommandContext(REGISTRY, null, false, console), out);
    }

    private static String exec(TestExecution execution, String... args) {
        return strip(execRaw(execution, args));
    }

    private static String execRaw(TestExecution execution, String... args) {
        CommandRunner.execute2(execution.context, args);
        return Strings.normalizeNewLines(execution.out.toString(UTF_8));
    }

    static String exec(String... args) {
        return exec(execution(false), args);
    }

    private static final class TestExecution {

        private final CommandContext context;
        private final ByteArrayOutputStream out;

        private TestExecution(CommandContext context, ByteArrayOutputStream out) {
            this.context = context;
            this.out = out;
        }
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
                    context.console().out().renderLine("foo");
                } else if (resolver.resolve(BAR)) {
                    context.console().out().renderLine("bar");
                } else {
                    context.console().out().renderLine("noop");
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
                String key = COMMON_OPTIONS.resolve(resolver).key;
                if (resolver.resolve(FOO)) {
                    context.console().out().renderLine("foo: " + key);
                } else {
                    context.console().out().renderLine(key);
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
