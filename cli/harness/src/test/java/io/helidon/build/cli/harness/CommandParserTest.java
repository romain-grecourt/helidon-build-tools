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

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import io.helidon.build.cli.harness.CommandModel.FlagInfo;
import io.helidon.build.cli.harness.CommandModel.KeyValueInfo;

import org.junit.jupiter.api.Test;

import static io.helidon.build.common.FileUtils.resourceAsPath;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.CoreMatchers.instanceOf;
import static org.hamcrest.CoreMatchers.is;
import static org.hamcrest.CoreMatchers.not;
import static org.hamcrest.CoreMatchers.nullValue;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasKey;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Test {@link CommandParser}.
 */
class CommandParserTest {

    @Test
    void testTrim() {
        CommandParser parser;
        CommandParser.Resolver resolver;
        CommandParameters cmd = new CommandParameters(
                new CommandModel.KeyValueInfo<>(String.class, "foo", "Foo", null, true));

        parser = new CommandParser("  command  ", " --foo ", "   bar ").parse();
        resolver = parser.parseCommand(cmd);

        assertThat(parser.commandName(), is("command"));
        assertThat(resolver.params().size(), is(1));
        assertThat(resolver.params(), hasKey("foo"));
        assertThat(resolver.params().get("foo"), is(instanceOf(CommandParser.KeyValueParam.class)));
        assertThat(((CommandParser.KeyValueParam) resolver.params().get("foo")).value(), is("bar"));
    }

    @Test
    void testCase() {
        CommandParser parser;
        CommandParser.Resolver resolver;

        parser = new CommandParser("COMMAND", "--HELP").parse();

        assertThat(parser.commandName(), is("command"));
        assertThat(parser.globalResolver().params().size(), is(1));
        assertThat(parser.globalResolver().params(), hasKey("help"));
        assertThat(parser.globalResolver().params().get("help"), is(instanceOf(CommandParser.FlagParam.class)));

        parser = new CommandParser("CoMmAnD", "--HeLp").parse();

        assertThat(parser.commandName(), is("command"));
        assertThat(parser.globalResolver().params().size(), is(1));
        assertThat(parser.globalResolver().params(), hasKey("help"));
        assertThat(parser.globalResolver().params().get("help"), is(instanceOf(CommandParser.FlagParam.class)));

        CommandParameters cmd = new CommandParameters(
                new CommandModel.KeyValueInfo<>(String.class, "foo", "Foo", null, true));
        parser = new CommandParser("cOmMaNd", "--fOo", "bAR").parse();
        resolver = parser.parseCommand(cmd);

        assertThat(parser.commandName(), is("command"));
        assertThat(resolver.params().size(), is(1));
        assertThat(resolver.params(), hasKey("foo"));
        assertThat(resolver.params().get("foo"), is(instanceOf(CommandParser.KeyValueParam.class)));
        assertThat(((CommandParser.KeyValueParam) resolver.params().get("foo")).value(), is("bAR"));
    }

    @Test
    void testInvalidCommandNames() {
        for (String name : List.of("-command", "command-", "great-command", "great_command")) {
            var parser = new CommandParser(name, "--help");
            var failure = assertThrows(CommandParserException.class, parser::parse);
            assertThat(failure.getMessage(), is(CommandParser.INVALID_COMMAND_NAME + ": " + name));
            assertThat(parser.commandName(), is(nullValue()));
            assertThat(parser.globalResolver().resolve(GlobalOptions.HELP_FLAG_INFO), is(true));
        }
    }

    @Test
    void testOptionNames() {
        CommandParser parser;
        CommandParser.Resolver resolver;

        assertThrows(CommandParserException.class,
                () -> new CommandParser("command", "---help").parse().parseCommand(),
                CommandParser.INVALID_OPTION_NAME + ": -help");

        assertThrows(CommandParserException.class,
                () -> new CommandParser("command", "--help-").parse().parseCommand(),
                CommandParser.INVALID_OPTION_NAME + ": help-");

        assertThrows(CommandParserException.class,
                () -> new CommandParser("command", "--please_help").parse().parseCommand(),
                CommandParser.INVALID_OPTION_NAME + ": please_help");

        CommandParameters cmd = new CommandParameters(
                new CommandModel.FlagInfo("please-help", "Please Help", true));
        parser = new CommandParser("command", "--please-help").parse();
        resolver = parser.parseCommand(cmd);

        assertThat(parser.commandName(), is("command"));
        assertThat(resolver.params().size(), is(1));
        assertThat(resolver.params(), hasKey("please-help"));
        assertThat(resolver.params().get("please-help"), is(instanceOf(CommandParser.FlagParam.class)));
    }

    @Test
    void testKeyValues() {
        CommandParameters cmd = new CommandParameters(
                new CommandModel.KeyValuesInfo<>(String.class, "foo", "Foo", true));

        assertThrows(CommandParserException.class,
                () -> new CommandParser("command", "--foo", "--foo", "bar").parse().parseCommand(cmd),
                CommandParser.INVALID_REPEATING_OPTION + ": foo");

        assertThrows(CommandParserException.class,
                () -> new CommandParser("command", "--foo", "1", "--foo").parse().parseCommand(cmd),
                CommandParser.INVALID_REPEATING_OPTION + ": foo");

        CommandParser parser;
        CommandParser.Resolver resolver;

        parser = new CommandParser("command", "--foo", "bar1", "--foo", "bar2").parse();
        resolver = parser.parseCommand(cmd);

        assertThat(resolver.params().size(), is(1));
        assertThat(resolver.params(), hasKey("foo"));
        assertThat(resolver.params().get("foo"), is(instanceOf(CommandParser.KeyValuesParam.class)));
        assertThat(((CommandParser.KeyValuesParam) resolver.params().get("foo")).values(), contains("bar1", "bar2"));

        parser = new CommandParser("command", "--foo", "bar1,bar2", "--foo", "bar3").parse();
        resolver = parser.parseCommand(cmd);

        assertThat(resolver.params().size(), is(1));
        assertThat(resolver.params(), hasKey("foo"));
        assertThat(resolver.params().get("foo"), is(instanceOf(CommandParser.KeyValuesParam.class)));
        assertThat(((CommandParser.KeyValuesParam) resolver.params().get("foo")).values(), contains("bar1", "bar2", "bar3"));
    }

    @Test
    void testProperties() {
        CommandParser parser;
        CommandParser.Resolver resolver;

        parser = new CommandParser("command", "-Dfoo=bar", "-Dbar=foo").parse();
        resolver = parser.parseCommand(new CommandParameters());

        assertThat(parser.globalResolver().properties().isEmpty(), is(true));
        assertThat(resolver.properties().get("foo"), is("bar"));
        assertThat(resolver.properties().get("bar"), is("foo"));
        assertThat(parser.parseCommand(new CommandParameters()).properties(), is(resolver.properties()));

        CommandParser noValuePropParser = new CommandParser("command", "-Dfoo").parse();

        assertThat(noValuePropParser.commandName(), is("command"));
        assertThat(parser.globalResolver().properties().isEmpty(), is(true));
        resolver = noValuePropParser.parseCommand(new CommandParameters());
        assertThat(resolver.properties().get("foo"), is(""));

        parser = new CommandParser("command", "-DfOo=Bar", " -DBAR=FOO ").parse();
        resolver = parser.parseCommand(new CommandParameters());

        assertThat(parser.globalResolver().properties().isEmpty(), is(true));
        assertThat(resolver.properties().get("fOo"), is("Bar"));
        assertThat(resolver.properties().get("BAR"), is("FOO"));

        parser = new CommandParser("-Dfoo=bar", "command").parse();
        assertThat(parser.globalResolver().properties().get("foo"), is("bar"));

        KeyValueInfo<String> param = new KeyValueInfo<>(String.class, "key1", "Key1", null, true);
        parser = new CommandParser("-Dfoo=bar", "command", "--key1", "-Dbob=alice").parse();
        resolver = parser.parseCommand(new CommandParameters(param));

        assertThat(parser.globalResolver().properties().get("foo"), is("bar"));
        assertThat(resolver.resolve(param), is("-Dbob=alice"));
    }

    enum DAY {
        MONDAY,
    }

    @Test
    void testResolve() {
        KeyValueInfo<DAY> param = new KeyValueInfo<>(DAY.class, "day", "day of the week", null, false);
        CommandParameters cmd = new CommandParameters(param);

        assertThat(new CommandParser("command", "--day", "MONDAY").parse().parseCommand(cmd).resolve(param), is(DAY.MONDAY));
        assertThat(new CommandParser("command", "--day", "monday").parse().parseCommand(cmd).resolve(param), is(DAY.MONDAY));
        assertThat(new CommandParser("command", "--day", "mOnDaY").parse().parseCommand(cmd).resolve(param), is(DAY.MONDAY));
        assertThrows(CommandParserException.class,
                () -> new CommandParser("command", "--day", "xxx").parse().parseCommand(cmd).resolve(param),
                CommandParser.INVALID_CHOICE + ": " + "xxx");
    }

    @Test
    void testGlobalOptions() throws IOException {
        CommandParser parser;
        CommandParser.Resolver resolver;
        GlobalOptions options;
        String propsFile = Files.createTempFile("empty", null).toString();

        parser = new CommandParser("command", "-Dfoo=bar", "--help", "--props-file", propsFile).parse();
        resolver = parser.parseCommand();
        options = new GlobalOptions(resolver.params());

        assertThat(options.help(), is(true));
        assertThat(options.version(), is(false));
        assertThat(options.propsFile(), is(propsFile));
        assertThat(parser.globalResolver().params().containsKey("help"), is(true));
        assertThat(resolver.params().containsKey("help"), is(true));
        assertThat(parser.globalResolver().properties().isEmpty(), is(true));
        assertThat(resolver.properties().getProperty("foo"), is("bar"));
    }

    @Test
    void testVersionFlag() {
        CommandParser parser = new CommandParser("--version").parse();
        assertThat(parser.commandName(), is("version"));
    }

    @Test
    void testDuplicateOptions() {
        FlagInfo verboseFlag1 = new FlagInfo("verbose", "Verbose log level", false);
        FlagInfo verboseFlag2 = new FlagInfo("verbose", "Verbose log level", false);
        CommandParameters cmd = new CommandParameters(verboseFlag1, verboseFlag2);

        CommandParser parser;
        CommandParser.Resolver resolver;

        parser = new CommandParser("command", "--verbose").parse();
        resolver = parser.parseCommand(cmd);
        assertThat(resolver.params().containsKey("verbose"), is(true));
        assertThat(resolver.params().get("verbose"), is(instanceOf(CommandParser.FlagParam.class)));
        assertThat(resolver.resolve(verboseFlag1), is(true));
        assertThat(resolver.resolve(verboseFlag2), is(true));
    }

    @Test
    void testArgsFileOptionWithExistingFile() {
        KeyValueInfo<String> param = new KeyValueInfo<>(String.class, "flavor", "flavor", null, false);
        CommandParameters cmd = new CommandParameters(param);

        URI argsFilePath = resourceAsPath("/args.txt", CommandParserTest.class).toUri();
        CommandParser parser = new CommandParser("command", "--args-file", Paths.get(argsFilePath).toString()).parse();
        CommandParser.Resolver resolver = parser.parseCommand(cmd);

        Map<String, CommandParser.Parameter> params = resolver.params();
        assertThat(params, not(hasKey("args-file")));
        assertThat(params.containsKey("help"), is(true));
        assertThat(((CommandParser.KeyValueParam) params.get("flavor")).value(), is("se"));

        Properties properties = resolver.properties();
        assertThat(properties.get("foo"), is("bar"));
    }

    @Test
    void testArgsFileOptionWithIncorrectFile() {
        UncheckedIOException e = assertThrows(
                UncheckedIOException.class,
                () -> new CommandParser("command", "--args-file", "not_existing_file.txt").parse()
        );
        assertThat(e.getMessage(), containsString("java.nio.file.NoSuchFileException: not_existing_file.txt"));
    }

    @Test
    void testPropsFileOptionWithExistingFile() {
        String argsFilePath = resourceAsPath("/test-props-file.properties", CommandParserTest.class).toString();
        KeyValueInfo<String> propsFileOption = new KeyValueInfo<>(String.class, "props-file", "properties file", null, false);
        CommandParameters cmd = new CommandParameters(propsFileOption);

        CommandParser parser = new CommandParser("command", "--props-file", argsFilePath).parse();
        CommandParser.Resolver resolver = parser.parseCommand(cmd);

        Properties properties = resolver.properties();
        assertThat(properties.get("security.atz"), is("abac"));
        assertThat(properties.get("flavor"), is("mp"));
        assertThat(properties.get("media"), is("json,multipart"));
    }

    @Test
    void testPropsFileOptionWithIncorrectFile() {
        KeyValueInfo<String> propsFileOption = new KeyValueInfo<>(String.class, "props-file", "properties file", null, false);
        CommandParameters cmd = new CommandParameters(propsFileOption);

        CommandParser parser = new CommandParser("command", "--props-file", "not_existing_props_file.txt").parse();

        UncheckedIOException e = assertThrows(
                UncheckedIOException.class,
                () -> parser.parseCommand(cmd));
        assertThat(e.getMessage(), containsString("NoSuchFileException: not_existing_props_file.txt"));
    }
}
