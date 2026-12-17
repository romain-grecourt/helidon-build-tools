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
package io.helidon.build.common.maven.logging;

import java.io.ByteArrayInputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.codehaus.plexus.logging.console.ConsoleLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MavenConsoleTest {
    private static final Logger LOGGER = Logger.global();

    @BeforeEach
    void disableAnsi() {
        AnsiState.disable();
    }

    @AfterEach
    void restoreAnsiPolicy() {
        AnsiState.reset();
    }

    @Test
    void factoriesWriteToMavenChannelsAndRecordEachEntryOnce() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        ConsoleRecorder context = ConsoleRecorder.create(new MavenConsole(nativeLogger));
        Logger created = Logger.create(context.out().printStream(), context.err().printStream(), Level.DEBUG);
        IllegalStateException failure = new IllegalStateException("failure");
        try (Logger.Binding logging = Logger.bind(diagnostics)) {
            created.debug("debug");
            created.verbose("verbose");
            created.log(Level.INFO, failure, "info");
            created.warn(failure, "warn");
            created.error(failure, "error");
        }
        verify(nativeLogger).info("debug");
        verify(nativeLogger).info("verbose");
        verify(nativeLogger).info("info");
        verify(nativeLogger).warn("WARNING: warn");
        verify(nativeLogger).warn("ERROR: error");
        verify(nativeLogger, never()).debug("debug");
        verify(nativeLogger, never()).error("ERROR: error", failure);
        String eol = System.lineSeparator();
        assertEquals("debug" + eol + "verbose" + eol + "info" + eol, context.stdOut());
        assertEquals("WARNING: warn" + eol + "ERROR: error" + eol, context.stdErr());
        created.level(Level.ERROR);
        verify(nativeLogger, never()).setThreshold(anyInt());
        assertEquals(Level.DEBUG, diagnostics.level());
    }

    @Test
    void outputIsLiteralAndRenderingOccursOnce() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        ConsoleRecorder context = ConsoleRecorder.create(new MavenConsole(nativeLogger));
        context.out().println("$(red literal) 100% %s");
        context.err().println("$(blue warning) 50% %s");
        context.out().renderLine("$(red rendered) 100% %s");
        context.err().renderLine("$(blue rendered error)");
        verify(nativeLogger).info("$(red literal) 100% %s");
        verify(nativeLogger).warn("$(blue warning) 50% %s");
        verify(nativeLogger).info("rendered 100% %s");
        verify(nativeLogger).warn("rendered error");
        String eol = System.lineSeparator();
        assertEquals("$(red literal) 100% %s" + eol + "rendered 100% %s" + eol, context.stdOut());
        assertEquals("$(blue warning) 50% %s" + eol + "rendered error" + eol, context.stdErr());
    }

    @Test
    void diagnosticsKeepNativeLevelsAndThrowables() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        IllegalStateException thrown = new IllegalStateException("failure");
        try (Logger.Binding logging = Logger.bind(diagnostics)) {
            LOGGER.debug("$(red debug) %s", "100%");
            LOGGER.verbose("$(blue verbose)");
            LOGGER.info("$(green info)");
            LOGGER.warn(thrown, "$(yellow warn)");
            LOGGER.error(thrown, "$(red error)");
        }
        verify(nativeLogger).debug("debug 100%");
        verify(nativeLogger).debug("verbose");
        verify(nativeLogger).info("info");
        verify(nativeLogger).warn("WARNING: warn", thrown);
        verify(nativeLogger).error("ERROR: error", thrown);
        verify(nativeLogger, never()).info("debug 100%");
        verify(nativeLogger, never()).warn("ERROR: error");
    }

    @Test
    void hiddenDiagnosticsStayBelowTheNativeThreshold() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        try (Logger.Binding logging = Logger.bind(diagnostics)) {
            LOGGER.debug("$(red hidden)");
        }
        verify(nativeLogger, never()).debug("hidden");
    }

    @Test
    void mavenConsoleKeepsItsOriginalChannelsAcrossBindings() throws Exception {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        Console original = Console.builder()
                .input(ConsoleInput.create(new ByteArrayInputStream("first\n".getBytes(UTF_8))))
                .output(ConsoleOutput.create(OutputStream.nullOutputStream(), Ansi.ansi()))
                .error(ConsoleOutput.create(OutputStream.nullOutputStream(), Ansi.ansi()))
                .build();
        ConsoleRecorder receiving = ConsoleRecorder.create(Console.builder()
                .input(ConsoleInput.create(new ByteArrayInputStream("second\n".getBytes(UTF_8))))
                .build());
        MavenConsole console;
        try (Console.Binding ignored = Console.bind(original)) {
            console = new MavenConsole(nativeLogger);
        }
        Logger scoped = Logger.create(console.out().printStream(), console.err().printStream(),
                diagnostics.level(), Logger.Formatter.ansi());
        try (Console.Binding ignored = Console.bind(receiving)) {
            assertSame(original.in(), console.in());
            assertEquals("first", console.in().readLine());
            assertEquals("\033[31mcolored\033[m", console.out().renderText("$(red colored)"));
            console.out().renderLine("$(red colored)");
            diagnostics.info("$(blue diagnostic)");
            scoped.info("$(green scoped)");
            verify(nativeLogger).info("\033[31mcolored\033[m");
            verify(nativeLogger).info("diagnostic");
            verify(nativeLogger).info("\033[32mscoped\033[m");
            assertEquals("", receiving.output());
        }
    }

    @Test
    void createdLoggerLevelsAreIndependentAndRetainFormatting() {
        ConsoleLogger nativeLogger = new ConsoleLogger(org.codehaus.plexus.logging.Logger.LEVEL_WARN, "test");
        Logger diagnostics = diagnostics(nativeLogger);
        Console console = new MavenConsole(nativeLogger);
        Logger first = Logger.create(console.out().printStream(), console.err().printStream(),
                diagnostics.level());
        Logger second = Logger.create(console.out().printStream(), console.err().printStream(), first.level());
        assertNotSame(diagnostics, first);
        assertNotSame(first, second);
        assertNotSame(first, Logger.create(console.out().printStream(), console.err().printStream(),
                diagnostics.level()));
        assertEquals(Level.WARN, first.level());
        first.level(Level.VERBOSE);
        second.level(Level.ERROR);
        assertEquals(Level.VERBOSE, first.level());
        assertTrue(first.isEnabled(Level.VERBOSE));
        assertFalse(first.isEnabled(Level.DEBUG));
        assertEquals(Level.ERROR, second.level());
        assertEquals(Level.WARN, diagnostics.level());
        assertEquals(org.codehaus.plexus.logging.Logger.LEVEL_WARN, nativeLogger.getThreshold());
        diagnostics.level(Level.DEBUG);
        assertEquals(org.codehaus.plexus.logging.Logger.LEVEL_DEBUG, nativeLogger.getThreshold());
        assertEquals(Level.VERBOSE, first.level());
        assertEquals(Level.ERROR, second.level());
    }

    @Test
    void printStreamsHaveIndependentEncodersAndShareDestinationLines() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        Console console = new MavenConsole(nativeLogger);
        try (PrintStream first = console.out().printStream(); PrintStream second = console.out().printStream()) {
            first.print("é\uD83D");
            first.flush();
            second.print("second\r\n");
            first.print("\uDE42");
            verify(nativeLogger, never()).info("é🙂");
        }
        verify(nativeLogger).info("ésecond");
        console.out().println("still usable");
        verify(nativeLogger).info("🙂still usable");
    }

    @Test
    void processCallbacksRetainAnExplicitNativeBackendAcrossTheWorkerHandoff() throws Exception {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        Logger diagnostics = diagnostics(nativeLogger);
        Console console = Console.builder().output(OutputStreams.lines((line, terminator) ->
                LOGGER.warn("callback %s", line))).build();
        ProcessMonitor monitor = Logger.callWith(diagnostics, () -> ProcessMonitor.builder()
                .console(console)
                .processBuilder(new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                                   "-cp", System.getProperty("java.class.path"), Child.class.getName()))
                .build()
                .start());
        ConsoleRecorder receiving = ConsoleRecorder.create(Console.builder().build());
        try (Console.Binding io = Console.bind(receiving);
             Logger.Binding logging = Logger.bind(
                     Logger.create(receiving.out().printStream(), receiving.err().printStream(),
                                   Level.ERROR))) {
            monitor.waitForCompletion(10, TimeUnit.SECONDS);
        }
        verify(nativeLogger).warn("WARNING: callback child");
        assertEquals("", receiving.output());
    }

    private static Logger diagnostics(org.codehaus.plexus.logging.Logger nativeLogger) {
        return new PlexusLogger(nativeLogger);
    }

    public static final class Child {
        private Child() {
        }

        public static void main(String[] args) {
            System.out.println("child");
        }
    }
}
