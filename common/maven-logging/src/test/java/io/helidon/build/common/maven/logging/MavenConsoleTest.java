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

import java.io.PrintStream;
import java.io.StringReader;
import java.util.List;

import io.helidon.build.common.InputStreams;
import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import org.codehaus.plexus.logging.console.ConsoleLogger;
import org.junit.jupiter.api.Test;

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
    @Test
    void factoriesWriteToMavenChannelsAndRecordEachEntryOnce() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        Console context = Console.builder().ansi(false).recorder(ConsoleRecorder.create()).build();
        MavenConsole console;
        try (Console.Binding ignored = Console.bind(context)) {
            console = new MavenConsole(nativeLogger);
        }
        Logger created;
        try (Console.Binding ignored = Console.bind(console)) {
            created = Logger.create(Console.global().out().printStream(), Console.global().err().printStream(),
                    Level.DEBUG, Console.global().ansi());
        }
        IllegalStateException failure = new IllegalStateException("failure");
        try (Logger.Binding logging = Logger.bind(diagnostics);
             Logger.Recorder recorder = Logger.recorder(Level.DEBUG).start()) {
            created.debug("debug");
            created.verbose("verbose");
            created.log(Level.INFO, failure, "info");
            created.warn(failure, "warn");
            created.error(failure, "error");
            assertEquals(List.of("debug", "verbose", "info", "WARNING: warn", "ERROR: error"), recorder.entries());
        }
        verify(nativeLogger).info("debug");
        verify(nativeLogger).info("verbose");
        verify(nativeLogger).info("info");
        verify(nativeLogger).warn("WARNING: warn");
        verify(nativeLogger).warn("ERROR: error");
        verify(nativeLogger, never()).debug("debug");
        verify(nativeLogger, never()).error("ERROR: error", failure);
        String eol = System.lineSeparator();
        assertEquals("debug" + eol + "verbose" + eol + "info" + eol, context.recorder().stdOut());
        assertEquals("WARNING: warn" + eol + "ERROR: error" + eol, context.recorder().stdErr());
        created.level(Level.ERROR);
        verify(nativeLogger, never()).setThreshold(anyInt());
        assertEquals(Level.DEBUG, diagnostics.level());
    }

    @Test
    void outputIsLiteralAndRenderingOccursOnce() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        Console context = Console.builder().recorder(ConsoleRecorder.create()).build();
        Console console;
        try (Console.Binding ignored = Console.bind(context)) {
            console = new MavenConsole(nativeLogger);
        }
        console.out().println("$(red literal) 100% %s");
        console.err().println("$(blue warning) 50% %s");
        console.out().renderLine("$(red rendered) 100% %s");
        console.err().renderLine("$(blue rendered error)");
        verify(nativeLogger).info("$(red literal) 100% %s");
        verify(nativeLogger).warn("$(blue warning) 50% %s");
        verify(nativeLogger).info("rendered 100% %s");
        verify(nativeLogger).warn("rendered error");
        String eol = System.lineSeparator();
        assertEquals("$(red literal) 100% %s" + eol + "rendered 100% %s" + eol, context.recorder().stdOut());
        assertEquals("$(blue warning) 50% %s" + eol + "rendered error" + eol, context.recorder().stdErr());
    }

    @Test
    void diagnosticsKeepNativeLevelsThrowablesAndSingleRecording() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        Console context = Console.builder().recorder(ConsoleRecorder.create()).build();
        Console console;
        try (Console.Binding ignored = Console.bind(context)) {
            console = new MavenConsole(nativeLogger);
        }
        IllegalStateException thrown = new IllegalStateException("failure");
        try (Logger.Binding logging = Logger.bind(diagnostics);
             Logger.Recorder recorder = Logger.recorder(Level.DEBUG).start()) {
            Logger.global().debug("$(red debug) %s", "100%");
            Logger.global().verbose("$(blue verbose)");
            Logger.global().info("$(green info)");
            Logger.global().warn(thrown, "$(yellow warn)");
            Logger.global().error(thrown, "$(red error)");
            assertEquals(List.of("debug 100%", "verbose", "info", "WARNING: warn", "ERROR: error"), recorder.entries());
        }
        verify(nativeLogger).debug("debug 100%");
        verify(nativeLogger).debug("verbose");
        verify(nativeLogger).info("info");
        verify(nativeLogger).warn("WARNING: warn", thrown);
        verify(nativeLogger).error("ERROR: error", thrown);
        verify(nativeLogger, never()).info("debug 100%");
        verify(nativeLogger, never()).warn("ERROR: error");
        assertEquals("", context.recorder().output());
    }

    @Test
    void hiddenDiagnosticsAreRecordedWithoutReachingNativeOutput() {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        Console context = Console.builder().recorder(ConsoleRecorder.create()).build();
        Console console;
        try (Console.Binding ignored = Console.bind(context)) {
            console = new MavenConsole(nativeLogger);
        }
        try (Logger.Binding logging = Logger.bind(diagnostics);
             Logger.Recorder recorder = Logger.recorder(Level.DEBUG).start()) {
            Logger.global().debug("$(red hidden)");
            assertEquals(List.of("hidden"), recorder.entries());
        }
        verify(nativeLogger, never()).debug("hidden");
        assertEquals("", context.recorder().output());
    }

    @Test
    void consoleDetachmentRetainsFixedContextAndSharedLogger() throws Exception {
        org.codehaus.plexus.logging.Logger nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger diagnostics = diagnostics(nativeLogger);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        Console original = Console.builder().input(ConsoleInput.create(InputStreams.utf8(new StringReader("first\n"))))
                .ansi(true).recorder(ConsoleRecorder.create()).build();
        Console receiving = Console.builder().input(ConsoleInput.create(InputStreams.utf8(new StringReader("second\n"))))
                .recorder(ConsoleRecorder.create()).build();
        MavenConsole console;
        try (Console.Binding ignored = Console.bind(original)) {
            console = new MavenConsole(nativeLogger);
        }
        Logger detached = Logger.create(console.out().printStream(), console.err().printStream(),
                diagnostics.level(), console.ansi());
        try (Console.Binding ignored = Console.bind(receiving)) {
            assertSame(console, console.detach());
            assertSame(diagnostics, diagnostics);
            assertSame(original.in(), console.in());
            assertSame(original.recorder(), console.recorder());
            assertEquals("first", console.in().readLine());
            assertTrue(console.ansi());
            console.out().renderLine("$(red colored)");
            diagnostics.info("$(blue diagnostic)");
            detached.info("$(green detached)");
            assertTrue(original.recorder().stdOut().contains("\u001b["));
            assertTrue(original.recorder().stdOut().contains("detached"));
            assertEquals("", receiving.recorder().output());
        }
    }

    @Test
    void createdLoggerLevelsAreIndependentAndRetainFormatting() {
        ConsoleLogger nativeLogger = new ConsoleLogger(org.codehaus.plexus.logging.Logger.LEVEL_WARN, "test");
        Logger diagnostics = diagnostics(nativeLogger);
        Console console = new MavenConsole(nativeLogger);
        Logger first = Logger.create(console.out().printStream(), console.err().printStream(),
                diagnostics.level(), console.ansi());
        Logger second = Logger.create(console.out().printStream(), console.err().printStream(), first.level(), console.ansi());
        assertNotSame(diagnostics, first);
        assertNotSame(first, second);
        assertNotSame(first, Logger.create(console.out().printStream(), console.err().printStream(),
                diagnostics.level(), console.ansi()));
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
                Logger.global().warn("callback %s", line))).build();
        ProcessMonitor monitor;
        try (Logger.Binding logging = Logger.bind(diagnostics)) {
            monitor = ProcessMonitor.builder().console(console).processBuilder(new ProcessBuilder(
                    Path.of(System.getProperty("java.home"), "bin", "java").toString(), "-cp",
                    System.getProperty("java.class.path"), Child.class.getName())).build().start();
        }
        Console receiving = Console.builder().recorder(ConsoleRecorder.create()).build();
        try (Console.Binding io = Console.bind(receiving);
             Logger.Binding logging = Logger.bind(
                     Logger.create(receiving.out().printStream(), receiving.err().printStream(),
                                   Level.ERROR, receiving.ansi()))) {
            monitor.waitForCompletion(10, TimeUnit.SECONDS);
        }
        verify(nativeLogger).warn("WARNING: callback child");
        assertEquals("", receiving.recorder().output());
    }

    private static Logger diagnostics(org.codehaus.plexus.logging.Logger nativeLogger) {
        try (Console.Binding ignored = Console.bind(Console.builder().ansi(false).build())) {
            return new PlexusLogger(nativeLogger);
        }
    }

    public static final class Child {
        private Child() {
        }

        public static void main(String[] args) {
            System.out.println("child");
        }
    }

}
