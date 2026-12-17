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
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandContextTest {

    private static final Logger LOGGER = Logger.global();

    @Test
    void testNestedExecutionSharesConsoleAndLogger() {
        AtomicReference<Console> parentConsole = new AtomicReference<>();
        AtomicReference<Console> childConsole = new AtomicReference<>();
        AtomicReference<Logger> parentLogger = new AtomicReference<>();
        AtomicReference<Logger> childLogger = new AtomicReference<>();
        TestRegistry registry = new TestRegistry();
        registry.register(new CallbackCommand("child", context -> {
            childConsole.set(context.console());
            childLogger.set(Logger.current());
        }));
        registry.register(new CallbackCommand("parent", context -> {
            parentConsole.set(context.console());
            parentLogger.set(Logger.current());
            context.execute("child");
        }));
        Console console = console(true);

        CommandRunner.execute2(new CommandContext(registry, null, false, console), "parent");

        assertSame(console, parentConsole.get());
        assertSame(parentConsole.get(), childConsole.get());
        assertSame(parentLogger.get(), childLogger.get());
    }

    @Test
    void testPlainOptionResolvedBeforeDefaultConsoleCreation() {
        AtomicReference<CommandContext> executed = new AtomicReference<>();
        TestRegistry registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", executed::set));
        CommandContext context = new CommandContext(registry, null, false, null);

        CommandRunner.execute2(context, "capture", "--plain");

        assertFalse(AnsiState.enabled());
        assertEquals("plain", executed.get().console().out().renderText("$(red plain)"));
    }

    @Test
    void testStandaloneAndEmbeddedVerbosityStayScoped() {
        Level global = LOGGER.level();
        String property = System.getProperty(Logger.LEVEL_PROPERTY);
        for (boolean embedded : new boolean[]{false, true}) {
            for (String flag : new String[]{"--debug", "--verbose", ""}) {
                TestRegistry registry = new TestRegistry();
                AtomicReference<Logger> captured = new AtomicReference<>();
                registry.register(new CallbackCommand("capture", context -> captured.set(Logger.current())));
                CommandContext context = new CommandContext(registry, null, embedded, console(false));
                String[] args = flag.isEmpty() ? new String[]{"capture"} : new String[]{"capture", flag};
                new CommandRunner(context, args).initProxy().execute();
                Level expected = flag.equals("--debug") ? Level.DEBUG : flag.equals("--verbose") ? Level.VERBOSE : Level.INFO;
                assertEquals(expected, captured.get().level());
                assertNotSame(Logger.global(), captured.get());
                assertEquals(global, LOGGER.level());
                assertEquals(property, System.getProperty(Logger.LEVEL_PROPERTY));
            }
        }
    }

    @Test
    void testPlainWinsOverAnsiPropertiesAndLeavesFixedRendererIntact() {
        String ansi = System.getProperty(AnsiState.PROPERTY);
        String legacy = System.getProperty("jansi.force");
        ConsoleRecorder fixed = ConsoleRecorder.create(console(true));
        TestRegistry registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", context -> {
            assertEquals(Level.DEBUG, LOGGER.level());
            assertEquals("plain", context.console().out().renderText("$(red plain)"));
            assertFalse(AnsiState.enabled());
            LOGGER.warn("$(red plain)");
        }));
        try {
            new CommandRunner(new CommandContext(registry, null, true, fixed),
                    new String[]{"capture", "--plain", "--debug", "-Dlog.level=ERROR", "-Djansi.force=true"})
                    .initProxy().execute();
            assertFalse(AnsiState.enabled());
            assertEquals("\033[31mfixed\033[m", fixed.out().renderText("$(red fixed)"));
            assertEquals("WARNING: plain" + System.lineSeparator(), fixed.stdErr());
        } finally {
            restoreProperty(AnsiState.PROPERTY, ansi);
            restoreProperty("jansi.force", legacy);
        }
    }

    @Test
    void testAmbientUtilitiesUseInvocationConsoleAndRestoreOuterBindingAfterFailure() {
        ConsoleRecorder supplied = ConsoleRecorder.create(Console.builder()
                .from(console(false))
                .build());
        ConsoleRecorder outer = ConsoleRecorder.create(Console.builder()
                .from(console(true))
                .build());
        AnsiState.disable();
        TestRegistry registry = new TestRegistry();
        registry.register(new CallbackCommand("failure", context -> {
            LOGGER.info("ambient output");
            throw new IllegalStateException("expected failure");
        }));
        try (Console.Binding ignored = Console.bind(outer)) {
            CommandContext.ExitAction result = new CommandRunner(new CommandContext(registry, null, true, supplied),
                    new String[]{"failure"}).execute();
            org.junit.jupiter.api.Assertions.assertThrows(Error.class, result::runExitAction);
            assertSame(outer, Console.current());
        }
        assertEquals("ambient output" + System.lineSeparator(), supplied.stdOut());
        assertEquals("ERROR: expected failure" + System.lineSeparator(), supplied.stdErr());
        assertEquals("", outer.output());
    }

    @Test
    void testErrorFlagPrintsStackTraceAndPreservesTheEmbeddedCause() {
        ConsoleRecorder output = ConsoleRecorder.create(console(false));
        IllegalStateException failure = new IllegalStateException("50% failed");
        TestRegistry registry = new TestRegistry();
        registry.register(new CallbackCommand("failure", context -> {
            throw failure;
        }));
        CommandContext.ExitAction result = new CommandRunner(new CommandContext(registry, null, true, output),
                new String[]{"failure", "--plain", "--error"}).execute();
        Error thrown = assertThrows(Error.class, result::runExitAction);
        assertSame(failure, thrown.getCause());
        assertEquals("50% failed", thrown.getMessage());
        assertTrue(output.stdErr().contains("java.lang.IllegalStateException: 50% failed"));
        assertTrue(output.stdErr().contains("\tat "));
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
                .input(ConsoleInput.empty())
                .output(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), ansi ? Ansi.ansi() : Ansi.plain()))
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
