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
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CommandContextTest {

    private static final Console CONSOLE = Console.global();
    private static final Logger LOGGER = Logger.global();

    @Test
    void testNestedCommandUsesAmbientConsole() {
        var parent = ConsoleRecorder.create(Console.quiet());
        var child = ConsoleRecorder.create(Console.quiet());
        var eol = System.lineSeparator();
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("child", context -> CONSOLE.out().println("child")));
        registry.register(new CallbackCommand("parent", context -> {
            CONSOLE.out().println("parent");
            Console.runWith(child, () -> context.execute("child"));
        }));
        var runner = new CommandRunner(new CommandContext(registry, null, true), new String[]{"parent"});

        Console.runWith(parent, runner::execute);

        assertThat(parent.stdOut(), is("parent" + eol));
        assertThat(child.stdOut(), is("child" + eol));
    }

    @Test
    void testEmbeddedVerbosityIsScoped() {
        assertLevel(Level.DEBUG, "capture", "--debug");
        assertLevel(Level.VERBOSE, "capture", "--verbose");
        assertLevel(Level.initial(), "capture");
    }

    @Test
    void testPlainDisablesAnsi() {
        var legacy = System.getProperty("jansi.force");
        var output = ConsoleRecorder.create(Console.builder()
                .output(Console.Output.create(OutputStream.nullOutputStream(), Ansi.global()))
                .build());
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", context -> CONSOLE.out().renderLine("$(red plain)")));
        var runner = new CommandRunner(new CommandContext(registry, null, true),
                new String[]{"capture", "--plain", "-Djansi.force=true"});
        try {
            AnsiState.enable();
            Console.runWith(output, () -> runner.initProxy().execute());

            assertThat(AnsiState.enabled(), is(false));
            assertThat(output.stdOut(), is("plain" + System.lineSeparator()));
        } finally {
            if (legacy == null) {
                System.clearProperty("jansi.force");
            } else {
                System.setProperty("jansi.force", legacy);
            }
        }
    }

    @Test
    void testErrorFlagShowsStackTrace() {
        var output = ConsoleRecorder.create(Console.quiet());
        var failure = new IllegalStateException("50% failed");
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("failure", context -> {
            throw failure;
        }));
        var result = new CommandRunner(new CommandContext(registry, null, true),
                new String[]{"failure", "--plain", "--error"}).execute();
        var thrown = assertThrows(Error.class, () -> Console.runWith(output, result::runExitAction));
        assertThat(thrown.getCause(), sameInstance(failure));
        assertThat(thrown.getMessage(), is("50% failed"));
        assertThat(output.stdErr(), containsString("java.lang.IllegalStateException: 50% failed"));
        assertThat(output.stdErr(), containsString("\tat "));
    }

    @AfterEach
    void restoreAnsiPolicy() {
        AnsiState.reset();
    }

    private static void assertLevel(Level expected, String... args) {
        var initial = LOGGER.level();
        var captured = new AtomicReference<Level>();
        var registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", context -> captured.set(LOGGER.level())));
        var runner = new CommandRunner(new CommandContext(registry, null, true), args);

        Console.runWith(Console.quiet(), () -> runner.initProxy().execute());

        assertThat(captured.get(), is(expected));
        assertThat(LOGGER.level(), is(initial));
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
