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
package io.helidon.build.cli.harness;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.helidon.build.common.RequirementFailure;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiException;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;
import io.helidon.build.common.test.utils.AmbientExtension;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ExtendWith(AmbientExtension.class)
class CommandContextTest {

    private static final Console CONSOLE = Console.global();
    private static final Logger LOGGER = Logger.global();

    @BeforeAll
    static void plainOutput() {
        AnsiState.disable();
    }

    @Test
    void testLogLevelOptions(LoggerRecorder logger) {
        String key = Logger.LEVEL_PROPERTY;
        String previous = System.getProperty(key);
        try {
            System.setProperty(key, "INFO");
            assertLevel(logger, Level.WARN, "capture");
            assertLevel(logger, Level.DEBUG, "capture", "--debug");
            assertLevel(logger, Level.VERBOSE, "capture", "--verbose");
            assertThat(System.getProperty(key), is("INFO"));

            assertLevel(logger, Level.DEBUG, "capture", "-Dlog.level=debug");
            assertThat(System.getProperty(key), is("debug"));
            assertLevel(logger, Level.DEBUG, "capture", "--debug", "-Dlog.level=ERROR");
            assertThat(System.getProperty(key), is("ERROR"));
            assertLevel(logger, Level.VERBOSE, "capture", "--verbose", "--debug", "-Dlog.level=WARN");
            assertThat(System.getProperty(key), is("WARN"));
        } finally {
            restoreProperty(key, previous);
        }
    }

    @Test
    void testPlainDisablesAnsi(ConsoleRecorder output) {
        AnsiState.enable();
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", context -> CONSOLE.out().renderLine("$(red plain)")));
        var runner = CommandRunner.builder().registry(registry).args("capture", "--plain").build();
        runner.execute();
        assertThat(output.stdOut(), is("plain" + System.lineSeparator()));
    }

    @Test
    void testCommandPropertyPreservesPlainOutput(ConsoleRecorder output) {
        String key = "jansi.force";
        String previous = System.getProperty(key);
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", context -> {
            assertThat(System.getProperty(key), is("true"));
            CONSOLE.out().renderLine("$(red plain)");
        }));
        try {
            var runner = CommandRunner.builder().registry(registry).args("capture", "-D" + key + "=true").build();
            runner.execute();
            assertThat(output.stdOut(), is("plain" + System.lineSeparator()));
        } finally {
            restoreProperty(key, previous);
        }
    }

    @Test
    void testErrorFlagRequestsStackTrace(ConsoleRecorder output) {
        var failure = new IllegalStateException("50% failed");
        var thrown = executeWithErrorFlag(failure);
        assertThat(thrown.getCause(), sameInstance(failure));
        assertThat(thrown.getMessage(), is("50% failed"));
        assertThat(thrown.showStackTrace(), is(true));
        assertThat(output.stdErr(), is(""));
    }

    @Test
    void testStyledFailureKeepsItsDirectCause() {
        String path = "/tmp/$(red logs)/100%";
        AnsiState.enable();
        var cause = new AnsiException("$(red Cannot open %s)", Ansi.escape(path));

        var thrown = executeWithErrorFlag(cause);

        assertThat(thrown.getCause(), sameInstance(cause));
        assertThat(thrown.getMessage(), is("Cannot open " + path));
        assertThat(Ansi.isStyled(cause.getMessage()), is(true));
        assertThat(cause.getMessage(), containsString(path));
        assertThat(thrown.showStackTrace(), is(false));
    }

    @Test
    void testOuterFailureSuppliesTheDiagnostic() {
        var styled = new AnsiException("$(red styled failure)");
        var original = new IllegalStateException("outer failure", styled);

        var thrown = executeWithErrorFlag(original);

        assertThat(thrown.getCause(), sameInstance(original));
        assertThat(thrown.getMessage(), is("outer failure"));
        assertThat(thrown.showStackTrace(), is(true));
    }

    @Test
    void testPlainRequirementFailureIsWrappedAndRendered() {
        AnsiState.enable();
        String message = "Cannot open /tmp/$(red logs)/100%";
        var requirement = new RequirementFailure("%s", message);

        var thrown = executeWithErrorFlag(requirement);

        assertThat(thrown.getMessage(), is(message));
        assertThat(thrown.getCause(), instanceOf(AnsiException.class));
        assertThat(Ansi.isStyled(thrown.getCause().getMessage()), is(true));
        assertThat(thrown.getCause().getMessage(), containsString(message));
        assertThat(thrown.getCause().getCause(), sameInstance(requirement));
        assertThat(thrown.showStackTrace(), is(false));
    }

    @Test
    void testWarningReturnsNormally(LoggerRecorder logger) {
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("warn", context -> LOGGER.warn("command warning")));
        var runner = CommandRunner.builder().registry(registry).args("warn").build();
        runner.execute();
        assertThat(logger.entries(), contains("WARNING: command warning"));
    }

    private static void restoreProperty(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }

    private static CommandFailedException executeWithErrorFlag(RuntimeException failure) {
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("failure", context -> {
            throw failure;
        }));
        var runner = CommandRunner.builder().registry(registry).args("failure", "--error").build();
        return assertThrows(CommandFailedException.class, runner::execute);
    }

    private static void assertLevel(LoggerRecorder logger, Level expected, String... args) {
        logger.level(Level.WARN);
        var captured = new AtomicReference<Level>();
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", context -> captured.set(LOGGER.level())));
        var runner = CommandRunner.builder().registry(registry).args(args).build();
        assertThat(LOGGER.level(), is(Level.WARN));

        runner.execute();

        assertThat(captured.get(), is(expected));
    }

    private static final class TestRegistry extends CommandRegistry {

        private TestRegistry() {
            super("", "test-cli", "A test CLI");
        }
    }

    private static final class CallbackCommand extends CommandModel {

        private final Consumer<CommandContext> callback;

        private CallbackCommand(String name, Consumer<CommandContext> callback) {
            super(new CommandInfo(name, name));
            this.callback = callback;
        }

        @Override
        public CommandExecution createExecution(CommandParser.Resolver resolver) {
            return callback::accept;
        }
    }
}
