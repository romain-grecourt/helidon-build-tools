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

import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CommandContextTest {

    private static final Logger LOGGER = Logger.global();

    @Test
    void testNestedCommandsShareBindings() {
        var parentConsole = new AtomicReference<Console>();
        var childConsole = new AtomicReference<Console>();
        var parentLogger = new AtomicReference<Logger>();
        var childLogger = new AtomicReference<Logger>();
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("child", context -> {
            childConsole.set(context.console());
            childLogger.set(Logger.current());
        }));
        registry.register(new CallbackCommand("parent", context -> {
            parentConsole.set(context.console());
            parentLogger.set(Logger.current());
            context.execute("child");
        }));
        var console = console(true);

        CommandRunner.execute2(new CommandContext(registry, null, false, console), "parent");

        assertThat(parentConsole.get(), sameInstance(console));
        assertThat(childConsole.get(), sameInstance(parentConsole.get()));
        assertThat(childLogger.get(), sameInstance(parentLogger.get()));
    }

    @Test
    void testPlainDisablesProcessAnsi() {
        var executed = new AtomicReference<CommandContext>();
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", executed::set));
        var context = new CommandContext(registry, null, false, null);

        AnsiState.enable();
        CommandRunner.execute2(context, "capture", "--plain");

        assertThat(AnsiState.enabled(), is(false));
        assertThat(executed.get().console().out().renderText("$(red plain)"), is("plain"));
    }

    @Test
    void testVerbosityIsScoped() {
        var global = LOGGER.level();
        var property = System.getProperty(Logger.LEVEL_PROPERTY);
        for (var embedded : new boolean[]{false, true}) {
            for (var flag : new String[]{"--debug", "--verbose", ""}) {
                var registry = new TestRegistry();
                var captured = new AtomicReference<Logger>();
                registry.register(new CallbackCommand("capture", context -> captured.set(Logger.current())));
                var context = new CommandContext(registry, null, embedded, console(false));
                var args = flag.isEmpty() ? new String[]{"capture"} : new String[]{"capture", flag};
                new CommandRunner(context, args).initProxy().execute();
                var expected = flag.equals("--debug") ? Level.DEBUG : flag.equals("--verbose") ? Level.VERBOSE : Level.INFO;
                assertThat(captured.get().level(), is(expected));
                assertThat(captured.get(), not(sameInstance(Logger.global())));
                assertThat(LOGGER.level(), is(global));
                assertThat(System.getProperty(Logger.LEVEL_PROPERTY), is(property));
            }
        }
    }

    @Test
    void testPlainOverridesAnsi() {
        var ansi = System.getProperty(AnsiState.PROPERTY);
        var legacy = System.getProperty("jansi.force");
        var fixed = ConsoleRecorder.create(console(true));
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", context -> {
            assertThat(context.console().out().renderText("$(red plain)"), is("plain"));
            assertThat(AnsiState.enabled(), is(false));
            context.console().err().renderLine("$(red plain)");
        }));
        try {
            new CommandRunner(new CommandContext(registry, null, true, fixed),
                    new String[]{"capture", "--plain", "-Djansi.force=true"})
                    .initProxy().execute();
            assertThat(AnsiState.enabled(), is(false));
            assertThat(fixed.out().renderText("$(red fixed)"), is("\033[31mfixed\033[m"));
            assertThat(fixed.stdErr(), is("plain" + System.lineSeparator()));
        } finally {
            restoreProperty(AnsiState.PROPERTY, ansi);
            restoreProperty("jansi.force", legacy);
        }
    }

    @Test
    void testRestoresBindingAfterFailure() {
        var supplied = ConsoleRecorder.create(console(false));
        var outer = ConsoleRecorder.create(console(true));
        AnsiState.disable();
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("failure", context -> {
            LOGGER.info("ambient output");
            throw new IllegalStateException("expected failure");
        }));
        try (var ignored = Console.bind(outer)) {
            var result = new CommandRunner(new CommandContext(registry, null, true, supplied),
                    new String[]{"failure"}).execute();
            assertThrows(Error.class, result::runExitAction);
            assertThat(Console.current(), sameInstance(outer));
        }
        assertThat(supplied.stdOut(), is("ambient output" + System.lineSeparator()));
        assertThat(supplied.stdErr(), is("ERROR: expected failure" + System.lineSeparator()));
        assertThat(outer.output(), is(""));
    }

    @Test
    void testErrorFlagShowsStackTrace() {
        var output = ConsoleRecorder.create(console(false));
        var failure = new IllegalStateException("50% failed");
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("failure", context -> {
            throw failure;
        }));
        var result = new CommandRunner(new CommandContext(registry, null, true, output),
                new String[]{"failure", "--plain", "--error"}).execute();
        var thrown = assertThrows(Error.class, result::runExitAction);
        assertThat(thrown.getCause(), sameInstance(failure));
        assertThat(thrown.getMessage(), is("50% failed"));
        assertThat(output.stdErr(), containsString("java.lang.IllegalStateException: 50% failed"));
        assertThat(output.stdErr(), containsString("\tat "));
    }

    @AfterEach
    void restoreAnsiPolicy() {
        AnsiState.reset();
    }

    private static void restoreProperty(String key, String value) {
        if (value == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, value);
        }
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(Console.Input.empty())
                .output(Console.Output.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(Console.Output.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .build();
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
