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
package io.helidon.build.common;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SuppressWarnings("BusyWait")
class ProcessMonitorTest {

    @Test
    void testDrainsOutputOnFailure() throws Exception {
        var capture = ConsoleRecorder.create(Console.quiet());
        var monitor = monitor(capture, "fail").start();
        while (monitor.isAlive()) {
            Thread.sleep(5);
        }
        var failure = assertThrows(ProcessMonitor.ProcessFailedException.class,
                () -> monitor.waitForCompletion(10, TimeUnit.SECONDS));
        assertThat(failure.getMessage(), containsString("exit code 17"));
        assertThat(capture.stdOut(), is("x".repeat(131_071) + "é🙂"));
        assertThat(capture.stdErr(), is("final error"));
    }

    @Test
    void testDrainsBeforeAndAfterExit() throws Exception {
        var destination = ConsoleRecorder.create(Console.quiet());
        var err = OutputStreams.lines(destination.err().outputStream(), line -> "[" + line + "]");
        var adapted = Console.builder().from(destination).error(err).build();
        var monitor = ProcessMonitor.builder().processBuilder(child("partial")).console(adapted)
                .closeAfterOutput(err).build().start();
        awaitOutput(destination, "partial");
        assertThat(destination.stdOut(), is("partial"));
        assertThat(monitor.isAlive(), is(true));
        monitor.waitForCompletion(10, TimeUnit.SECONDS);
        assertThat(destination.stdOut(), is("partial complete"));
        assertThat(destination.stdErr(), is("[é🙂]\r\n[]\n[last]"));
        destination.err().print(" open");
        assertThat(destination.stdErr(), is("[é🙂]\r\n[]\n[last] open"));
    }

    @Test
    void testOutputAdapterUsesCallerAnsiState() throws Exception {
        var ansi = AnsiState.create(false);
        var captured = ConsoleRecorder.create(Console.quiet());
        var console = Console.builder().from(captured).outputLines(line -> {
            assertThat(AnsiState.current(), sameInstance(ansi));
            assertThat(AnsiState.enabled(), is(false));
            return line;
        }).build();

        var process = Ambient.callWith(Ambient.of(ansi), () -> monitor(console, "partial").start());
        process.waitForCompletion(10, TimeUnit.SECONDS);

        assertThat(captured.stdOut(), is("partial complete"));
    }

    @Test
    void testOutputAdapterUsesCallerLogger() throws Exception {
        var logger = Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.WARN);
        var recorded = LoggerRecorder.create(logger, Logger.Formatter.plain(), Level.WARN);
        var console = Console.builder().outputLines(line -> {
            Logger.global().warn("callback %s", line);
            return line;
        }).build();

        var process = Logger.callWith(recorded, () -> monitor(console, "line").start());
        process.waitForCompletion(10, TimeUnit.SECONDS);

        assertThat(recorded.output(), is("WARNING: callback done" + System.lineSeparator()));
    }

    @Test
    void testFinalizesRecordedLineAdaptersOnExit() throws Exception {
        var displayed = ConsoleRecorder.create(Console.quiet());
        var captured = ConsoleRecorder.create(Console.builder()
                .from(displayed)
                .outputLines(line -> "[" + line + "]")
                .errorLines(line -> !line.isEmpty(), line -> "[" + line + "]")
                .build());

        monitor(captured, "partial").execute(10, TimeUnit.SECONDS);

        assertThat(captured.stdOut(), is("partial complete"));
        assertThat(captured.stdErr(), is("é🙂\r\n\nlast"));
        assertThat(displayed.stdOut(), is("[partial complete]"));
        assertThat(displayed.stdErr(), is("[é🙂]\r\n[last]"));
        try (var error = captured.err().outputStream()) {
            error.write("next".getBytes(UTF_8));
        }
        assertThat(captured.stdErr(), is("é🙂\r\n\nlastnext"));
        assertThat(displayed.stdErr(), is("[é🙂]\r\n[last][next]"));
    }

    @Test
    void testUsesConsoleBoundAtStart() throws Exception {
        var console = ConsoleRecorder.create(Console.quiet());
        var monitor = ProcessMonitor.builder()
                .processBuilder(child("echo"))
                .console(Console.global())
                .build();

        Console.runWith(console, monitor::start);
        monitor.waitForCompletion(10, TimeUnit.SECONDS);

        assertThat(console.stdOut(), is(""));
        assertThat(console.stdErr(), is("eof"));
    }

    @Test
    void testDrainsConcurrentChildren() throws Exception {
        var console = ConsoleRecorder.create(Console.quiet());
        var monitors = new ArrayList<ProcessMonitor>();
        for (var i = 0; i < 8; i++) {
            monitors.add(monitor(console, "short").start());
        }
        for (var monitor : monitors) {
            monitor.waitForCompletion(10, TimeUnit.SECONDS);
        }
        assertThat(console.stdOut(), is("done".repeat(8)));
    }

    @Test
    void testDrainsShutdownOutput() throws Exception {
        var capture = ConsoleRecorder.create(Console.quiet());
        var monitor = monitor(capture, "shutdown-output").start();
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!capture.stdOut().contains("ready") && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertThat(capture.stdOut(), is("ready"));
        monitor.stop();
        if (!System.getProperty("os.name").startsWith("Windows")) {
            assertThat(capture.stdErr(), is("shutdown é🙂"));
        }
    }

    @Test
    void testChildCanCloseStdin() throws Exception {
        var console = ConsoleRecorder.create(Console.quiet());
        monitor(console, "close-input").execute(10, TimeUnit.SECONDS);
        assertThat(console.stdOut(), is("closed"));
    }

    @Test
    void testReportsWriteFailures() throws Exception {
        var console = Console.builder()
                .output(new OutputStream() {
                    @Override
                    public void write(int value) throws IOException {
                        throw new IOException("destination failed");
                    }
                })
                .build();
        var monitor = monitor(console, "short").start();
        var failure = assertThrows(IllegalStateException.class,
                () -> monitor.waitForCompletion(10, TimeUnit.SECONDS));
        assertThat(failure.getCause().getMessage(), is("destination failed"));
    }

    @Test
    void testDrainsShortLivedChildren() throws Exception {
        for (var i = 0; i < 20; i++) {
            var capture = ConsoleRecorder.create(Console.quiet());
            monitor(capture, "short").execute(5, TimeUnit.SECONDS);
            assertThat(capture.stdOut(), is("done"));
        }
    }

    @Test
    void testBusyChildDoesNotStarveOthers() throws Exception {
        var busy = monitor(Console.quiet(), "busy").start();
        var quiet = monitor(Console.quiet(), "wait").start();
        try {
            for (var i = 0; i < 4; i++) {
                var capture = ConsoleRecorder.create(Console.quiet());
                monitor(capture, "short").execute(5, TimeUnit.SECONDS);
                assertThat(capture.stdOut(), is("done"));
            }
            assertThat(busy.isAlive(), is(true));
            assertThat(quiet.isAlive(), is(true));
        } finally {
            busy.stop();
            quiet.stop();
        }
    }

    @Test
    void testDescendantDoesNotDelayExit() throws Exception {
        var parentOutput = ConsoleRecorder.create(Console.quiet());
        var parent = monitor(parentOutput, "spawn").start();
        ProcessHandle descendant = null;
        try {
            awaitOutput(parentOutput, "\n");
            var pid = parentOutput.stdOut().lines().findFirst().orElseThrow();
            descendant = ProcessHandle.of(Long.parseLong(pid)).orElseThrow();
            var otherOutput = ConsoleRecorder.create(Console.quiet());
            var other = monitor(otherOutput, "short").start();
            parent.waitForCompletion(5, TimeUnit.SECONDS);
            other.waitForCompletion(5, TimeUnit.SECONDS);
            assertThat(descendant.isAlive(), is(true));
            assertThat(parentOutput.stdOut(), endsWith("final é🙂"));
            assertThat(parentOutput.stdErr(), is("final error"));
            assertThat(otherOutput.stdOut(), is("done"));
        } finally {
            if (descendant != null) {
                descendant.destroyForcibly();
            }
            if (parent.isAlive()) {
                parent.stop();
            }
        }
    }

    @Test
    void testReadsRedirectedStdin() throws Exception {
        var file = Files.createTempFile("process-input", ".txt");
        try {
            Files.writeString(file, "file é🙂", UTF_8);
            var console = ConsoleRecorder.create(Console.builder()
                    .input(unusedInput())
                    .build());
            ProcessMonitor.builder().processBuilder(child("echo").redirectInput(file.toFile()))
                    .console(console).build().execute(5, TimeUnit.SECONDS);
            assertThat(console.stdOut(), is("file é🙂"));
            assertThat(console.stdErr(), is("eof"));
            var inherited = ConsoleRecorder.create(Console.builder().input(console.in()).build());
            ProcessMonitor.builder().processBuilder(child("short").redirectInput(ProcessBuilder.Redirect.INHERIT))
                    .console(inherited).build().execute(5, TimeUnit.SECONDS);
            assertThat(inherited.stdOut(), is("done"));
        } finally {
            Files.delete(file);
        }
    }

    @Test
    void testDefaultStdinIsEof() throws Exception {
        var captured = ConsoleRecorder.create(Console.builder().input(unusedInput()).build());
        monitor(captured, "echo").execute(5, TimeUnit.SECONDS);

        assertThat(captured.stdOut(), is(""));
        assertThat(captured.stdErr(), is("eof"));
    }

    @Test
    void testChildInheritsPromptRemainder() throws Exception {
        var process = child("prompt-handoff").start();
        try (var stdout = process.getInputStream(); var stderr = process.getErrorStream()) {
            try (var stdin = process.getOutputStream()) {
                stdin.write("answer\r\né🙂\nremaining".getBytes(UTF_8));
            }
            assertThat("Prompt child did not exit", process.waitFor(10, TimeUnit.SECONDS), is(true));
            var error = new String(stderr.readAllBytes(), UTF_8);
            assertThat(error, process.exitValue(), is(0));
            assertThat(new String(stdout.readAllBytes(), UTF_8).replace("\r\n", "\n"), is("answer\né🙂\nremaining"));
            assertThat(error, is("eof"));
        } finally {
            process.destroyForcibly();
        }
    }

    @Test
    void testClosesAdapterOnStartFailure() {
        var closed = new AtomicBoolean();
        var console = Console.builder().input(unusedInput()).build();
        var monitor = ProcessMonitor.builder().processBuilder(new ProcessBuilder("missing-process-monitor-command"))
                .console(console).closeAfterOutput(() -> closed.set(true)).build();
        assertThrows(IOException.class, monitor::start);
        assertThat(closed.get(), is(true));
    }

    @Test
    void testCleansUpOnStderrFailure() throws Exception {
        var flushed = new AtomicBoolean();
        var destination = OutputStreams.delegate((bytes, offset, length) -> { }, () -> flushed.set(true), () -> { });
        var output = Console.Output.create(destination);
        var console = new Console() {
            @Override
            public Console.Input in() {
                return Console.Input.empty();
            }

            @Override
            public Console.Output out() {
                return output;
            }

            @Override
            public Console.Output err() {
                throw new IllegalStateException("stderr unavailable");
            }
        };
        var monitor = monitor(console, "wait");
        assertThat(assertThrows(IllegalStateException.class, monitor::start).getMessage(), is("stderr unavailable"));
        assertThat(flushed.get(), is(true));
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (monitor.isAlive() && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertThat(monitor.isAlive(), is(false));
    }

    private static void awaitOutput(ConsoleRecorder recorder, String text) throws InterruptedException {
        var end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!recorder.stdOut().contains(text) && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertThat(recorder.stdOut(), containsString(text));
    }

    private static Console.Input unusedInput() {
        return Console.Input.create(new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("process must use a native input redirect");
            }
        });
    }

    private static ProcessMonitor monitor(Console console, String mode) {
        return ProcessMonitor.builder()
                .processBuilder(child(mode))
                .console(console)
                .build();
    }

    private static ProcessBuilder child(String mode) {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Child.class.getName(), mode);
    }

    @SuppressWarnings("ALL")
    public static final class Child {
        public static void main(String[] args) throws Exception {
            switch (args[0]) {
                case "prompt-handoff":
                    System.out.println(Console.global().in().readLine());
                    System.out.flush();
                    ProcessMonitor.builder()
                            .processBuilder(child("echo").redirectInput(ProcessBuilder.Redirect.INHERIT))
                            .build().execute(5, TimeUnit.SECONDS);
                    break;
                case "echo":
                    System.out.write(System.in.readAllBytes());
                    System.out.flush();
                    System.err.print("eof");
                    break;
                case "fail":
                    System.out.write(("x".repeat(131_071) + "é🙂").getBytes(UTF_8));
                    System.out.flush();
                    System.err.print("final error");
                    System.err.flush();
                    System.exit(17);
                    break;
                case "partial":
                    System.out.print("partial");
                    System.out.flush();
                    Thread.sleep(500);
                    System.out.print(" complete");
                    for (var value : "é🙂\r\n\nlast".getBytes(UTF_8)) {
                        System.err.write(value);
                        System.err.flush();
                    }
                    break;
                case "shutdown-output":
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> System.err.print("shutdown é🙂")));
                    System.out.print("ready");
                    System.out.flush();
                    Thread.sleep(60_000);
                    break;
                case "close-input":
                    System.in.close();
                    System.out.print("closed");
                    Thread.sleep(200);
                    break;
                case "short":
                    System.out.print("done");
                    break;
                case "line":
                    System.out.println("done");
                    break;
                case "spawn":
                    var descendant = child("wait").inheritIO().start();
                    System.out.println(descendant.pid());
                    System.out.write("final é🙂".getBytes(UTF_8));
                    System.err.print("final error");
                    break;
                case "busy":
                    var bytes = new byte[8192];
                    while (true) {
                        System.out.write(bytes);
                        System.out.flush();
                    }
                case "wait":
                    Thread.sleep(60_000);
                    break;
                default:
                    throw new IllegalArgumentException(args[0]);
            }
        }
    }
}
