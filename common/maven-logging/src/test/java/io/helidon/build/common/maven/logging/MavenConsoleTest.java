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
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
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
    void testRecordsMavenOutputOnce() {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        var context = ConsoleRecorder.create(new MavenConsole(nativeLogger));
        var logger = Logger.create(context.out().printStream(), context.err().printStream(), Level.INFO);

        logger.info("info");
        logger.warn("warn");
        logger.error("error");

        verify(nativeLogger).info("info");
        verify(nativeLogger).warn("WARNING: warn");
        verify(nativeLogger).warn("ERROR: error");
        var eol = System.lineSeparator();
        assertThat(context.stdOut(), is("info" + eol));
        assertThat(context.stdErr(), is("WARNING: warn" + eol + "ERROR: error" + eol));
    }

    @Test
    void testRendersOutputOnce() {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        var context = ConsoleRecorder.create(new MavenConsole(nativeLogger));
        context.out().println("$(red literal) 100% %s");
        context.err().println("$(blue warning) 50% %s");
        context.out().renderLine("$(red rendered) 100% %s");
        context.err().renderLine("$(blue rendered error)");
        verify(nativeLogger).info("$(red literal) 100% %s");
        verify(nativeLogger).warn("$(blue warning) 50% %s");
        verify(nativeLogger).info("rendered 100% %s");
        verify(nativeLogger).warn("rendered error");
        var eol = System.lineSeparator();
        assertThat(context.stdOut(), is("$(red literal) 100% %s" + eol + "rendered 100% %s" + eol));
        assertThat(context.stdErr(), is("$(blue warning) 50% %s" + eol + "rendered error" + eol));
    }

    @Test
    void testKeepsMavenChannels() throws Exception {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        var original = Console.builder()
                .input(Console.Input.create(new ByteArrayInputStream("first\n".getBytes(UTF_8))))
                .output(Console.Output.create(OutputStream.nullOutputStream(), Ansi.ansi()))
                .error(Console.Output.create(OutputStream.nullOutputStream(), Ansi.ansi()))
                .build();
        var receiving = ConsoleRecorder.create(Console.builder()
                .input(Console.Input.create(new ByteArrayInputStream("second\n".getBytes(UTF_8))))
                .build());
        var console = Console.callWith(original, () -> new MavenConsole(nativeLogger));
        Console.runWith(receiving, () -> {
            assertThat(console.in(), sameInstance(original.in()));
            assertThat(console.in().readLine(), is("first"));
            assertThat(console.out().renderText("$(red colored)"), is("\033[31mcolored\033[m"));
            console.out().renderLine("$(red colored)");
            verify(nativeLogger).info("\033[31mcolored\033[m");
            assertThat(receiving.output(), is(""));
        });
    }

    @Test
    void testPrintStreamsShareLines() {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        var console = new MavenConsole(nativeLogger);
        try (var first = console.out().printStream(); var second = console.out().printStream()) {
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
    void testForwardsUnterminatedChildLines() throws Exception {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        var console = new MavenConsole(nativeLogger);
        try (var out = OutputStreams.lines((line, terminator) -> console.out().println(line));
             var err = OutputStreams.lines((line, terminator) -> console.err().println(line))) {
            ProcessMonitor.builder()
                    .console(Console.builder().output(out).error(err).build())
                    .processBuilder(new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                                       "-cp", System.getProperty("java.class.path"),
                                                       Child.class.getName(), "unterminated"))
                    .build()
                    .execute(10, TimeUnit.SECONDS);
        }
        verify(nativeLogger).info("final output");
        verify(nativeLogger).warn("final warning");
    }

    @Test
    void testWorkerKeepsNativeLogger() throws Exception {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        var diagnostics = diagnostics(nativeLogger);
        var console = Console.builder().output(OutputStreams.lines((line, terminator) ->
                LOGGER.warn("callback %s", line))).build();
        var monitor = Logger.callWith(diagnostics, () -> ProcessMonitor.builder()
                .console(console)
                .processBuilder(new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                                   "-cp", System.getProperty("java.class.path"), Child.class.getName()))
                .build()
                .start());
        var receiving = ConsoleRecorder.create(Console.quiet());
        var logger = Logger.create(receiving.out().printStream(), receiving.err().printStream(), Level.ERROR);
        Console.runWith(receiving, () -> Logger.runWith(logger, () -> monitor.waitForCompletion(10, TimeUnit.SECONDS)));
        verify(nativeLogger).warn("callback child");
        assertThat(receiving.output(), is(""));
    }

    private static Logger diagnostics(org.codehaus.plexus.logging.Logger nativeLogger) {
        return new PlexusLogger(nativeLogger);
    }

    public static final class Child {
        private Child() {
        }

        public static void main(String[] args) {
            if (args.length == 0) {
                System.out.println("child");
            } else {
                System.out.print("final output");
                System.err.print("final warning");
            }
        }
    }
}
