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

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandContextTest {

    @Test
    void testNestedExecutionSharesConsoleAndLogger() {
        AtomicReference<Console> parentConsole = new AtomicReference<>();
        AtomicReference<Console> childConsole = new AtomicReference<>();
        AtomicReference<Logger> parentLogger = new AtomicReference<>();
        AtomicReference<Logger> childLogger = new AtomicReference<>();
        TestRegistry registry = new TestRegistry();
        registry.register(new CallbackCommand("child", context -> {
            childConsole.set(context.console());
            childLogger.set(context.logger());
        }));
        registry.register(new CallbackCommand("parent", context -> {
            parentConsole.set(context.console());
            parentLogger.set(context.logger());
            context.execute("child");
        }));
        Console console = console(true);

        CommandRunner.execute2(new CommandContext(registry, null, false, console), "parent");

        assertNotSame(console, parentConsole.get());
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

        assertFalse(executed.get().console().ansi());
    }

    @Test
    void testStandaloneAndEmbeddedVerbosityStayScoped() {
        Level global = Logger.global().level();
        String property = System.getProperty(Logger.LEVEL_PROPERTY);
        for (boolean embedded : new boolean[]{false, true}) {
            for (String flag : new String[]{"--debug", "--verbose", ""}) {
                TestRegistry registry = new TestRegistry();
                AtomicReference<Logger> captured = new AtomicReference<>();
                registry.register(new CallbackCommand("capture", context -> captured.set(context.logger())));
                CommandContext context = new CommandContext(registry, null, embedded, console(false));
                String[] args = flag.isEmpty() ? new String[]{"capture"} : new String[]{"capture", flag};
                new CommandRunner(context, args).initProxy().execute();
                Level expected = flag.equals("--debug") ? Level.DEBUG : flag.equals("--verbose") ? Level.VERBOSE : Level.INFO;
                assertEquals(expected, captured.get().level());
                assertNotSame(Logger.global(), captured.get());
                assertEquals(global, Logger.global().level());
                assertEquals(property, System.getProperty(Logger.LEVEL_PROPERTY));
            }
        }
    }

    @Test
    void testScopedPropertiesAndExplicitFlagPrecedenceLeaveCallerAndJvmSettingsUnchanged() {
        String ansiProperty = System.getProperty(Console.ANSI_PROPERTY);
        String forceProperty = System.getProperty("jansi.force");
        String logProperty = System.getProperty(Logger.LEVEL_PROPERTY);
        Console caller = Console.builder()
                .from(console(true))
                .build();
        String[][] cases = {
                {"-Dlog.level=ERROR", "-Dio.helidon.build.ansi=false"},
                {"--debug", "-Dlog.level=ERROR"},
                {"--debug", "--verbose", "-Dlog.level=ERROR"},
                {"--plain", "-Dio.helidon.build.ansi=true", "-Djansi.force=true"},
                {"-Dio.helidon.build.ansi=false", "-Djansi.force=true"},
                {}
        };
        Level[] levels = {Level.ERROR, Level.DEBUG, Level.VERBOSE, Level.INFO, Level.INFO, Level.INFO};
        boolean[] modes = {false, true, true, false, true, true};
        for (int i = 0; i < cases.length; i++) {
            TestRegistry registry = new TestRegistry();
            AtomicReference<CommandContext> executed = new AtomicReference<>();
            registry.register(new CallbackCommand("capture", executed::set));
            String[] args = new String[cases[i].length + 1];
            args[0] = "capture";
            System.arraycopy(cases[i], 0, args, 1, cases[i].length);
            new CommandRunner(new CommandContext(registry, null, true, caller), args).initProxy().execute();
            assertEquals(levels[i], executed.get().logger().level());
            assertEquals(modes[i], executed.get().console().ansi());
            assertTrue(caller.ansi());
            assertEquals(ansiProperty, System.getProperty(Console.ANSI_PROPERTY));
            assertEquals(forceProperty, System.getProperty("jansi.force"));
            assertEquals(logProperty, System.getProperty(Logger.LEVEL_PROPERTY));
        }
    }

    @Test
    void testAmbientUtilitiesUseInvocationConsoleAndRestoreOuterBindingAfterFailure() {
        Console supplied = Console.builder()
                .from(console(false))
                .recorder(ConsoleRecorder.create())
                .build();
        Console outer = Console.builder()
                .from(console(true))
                .recorder(ConsoleRecorder.create())
                .build();
        TestRegistry registry = new TestRegistry();
        registry.register(new CallbackCommand("failure", context -> {
            assertEquals(context.logger().level(), Logger.global().level());
            Logger.global().info("ambient output");
            throw new IllegalStateException("expected failure");
        }));
        try (Console.Binding ignored = Console.bind(outer)) {
            CommandContext.ExitAction result = new CommandRunner(new CommandContext(registry, null, true, supplied),
                    new String[]{"failure"}).execute();
            org.junit.jupiter.api.Assertions.assertThrows(Error.class, result::runExitAction);
            assertTrue(Console.global().ansi());
            assertSame(outer.recorder(), Console.global().recorder());
        }
        assertEquals("ambient output" + System.lineSeparator(), supplied.recorder().stdOut());
        assertEquals("ERROR: expected failure" + System.lineSeparator(), supplied.recorder().stdErr());
        assertEquals("", outer.recorder().output());
    }

    @Test
    void loggerRequiresOutputInitializationAndFollowsSharedLevelChanges() {
        Console supplied = console(false);
        CommandContext uninitialized = new CommandContext(new TestRegistry(), null, true, supplied);
        assertThrows(IllegalStateException.class, uninitialized::logger);
        assertThrows(IllegalStateException.class, new CommandContext(uninitialized)::logger);
        TestRegistry registry = new TestRegistry();
        registry.register(new CallbackCommand("capture", context -> {
            Console console = context.console();
            assertSame(context.logger(), Logger.current());
            Logger.global().level(Level.WARN);
            assertEquals(Level.WARN, context.logger().level());
            CommandContext copy = new CommandContext(context);
            assertSame(console, copy.console());
            assertSame(context.logger(), copy.logger());
            copy.verbosity(CommandContext.Verbosity.DEBUG);
            assertEquals(Level.DEBUG, context.logger().level());
        }));
        new CommandRunner(new CommandContext(registry, null, true, supplied), new String[]{"capture"}).execute();
    }

    private static Console console(boolean ansi) {
        return Console.builder()
                .input(new BufferedReader(new StringReader("")))
                .output(new PrintStream(new ByteArrayOutputStream(), false, UTF_8))
                .error(new PrintStream(new ByteArrayOutputStream(), false, UTF_8))
                .ansi(ansi)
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
