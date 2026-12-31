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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.ISO_8859_1;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SuppressWarnings("BusyWait")
class ProcessMonitorTest {
    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    @Test
    void testDrainsOutputOnFailure() throws Exception {
        var capture = ConsoleRecorder.create(Console.quiet());
        try (var monitor = invocation(capture, "fail").start()) {
            while (monitor.isAlive()) {
                Thread.sleep(5);
            }
            var failure = assertThrows(ProcessInvocation.ProcessFailedException.class,
                                       () -> monitor.await(Duration.ofSeconds(10)));
            assertThat(failure.getMessage(), containsString("exit code 17"));
            assertThat(failure.process(), sameInstance(monitor));
        }
        assertThat(capture.stdOut(), is("x".repeat(131_071) + "é🙂"));
        assertThat(capture.stdErr(), is("final error"));
    }

    @Test
    void testDrainsBeforeAndAfterExit() throws Exception {
        var destination = ConsoleRecorder.create(Console.quiet());
        var adapted = Console.builder().from(destination).errorLines(line -> "[" + line + "]").build();
        try (var monitor = invocation("partial").console(adapted).start()) {
            awaitOutput(destination, "partial");
            assertThat(destination.stdOut(), is("partial"));
            assertThat(monitor.isAlive(), is(true));
            monitor.await(Duration.ofSeconds(10));
        }
        assertThat(destination.stdOut(), is("partial complete"));
        assertThat(destination.stdErr(), is("[é🙂]\r\n[]\n[last]"));
        destination.err().print(" open");
        assertThat(destination.stdErr(), is("[é🙂]\r\n[]\n[last] open"));
    }

    @Test
    void testReportsOutputCloseFailuresInOrder() throws Exception {
        var stdoutFailure = new IOException("stdout");
        var stderrFailure = new IOException("stderr");
        var resourceFailure = new IOException("resource");
        try (var monitor = invocation(Console.quiet(), "partial")
                .outputLines((line, terminator) -> {
                    if (terminator.isEmpty()) {
                        throw stdoutFailure;
                    }
                })
                .errorLines((line, terminator) -> {
                    if (terminator.isEmpty()) {
                        throw stderrFailure;
                    }
                })
                .closeAfterOutput(() -> {
                    throw new UncheckedIOException(resourceFailure);
                })
                .start()) {
            var failure = assertThrows(IllegalStateException.class, () -> monitor.await(Duration.ofSeconds(10)));
            assertThat(failure.getCause(), sameInstance(stdoutFailure));
            assertThat(List.of(stdoutFailure.getSuppressed()), is(List.of(stderrFailure, resourceFailure)));
        }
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

        try (var process = Ambient.callWith(Ambient.of(ansi), () -> invocation(console, "partial").start())) {
            process.await(Duration.ofSeconds(10));
        }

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

        try (var process = Logger.callWith(recorded, () -> invocation(console, "line").start())) {
            process.await(Duration.ofSeconds(10));
        }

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

        try (var process = invocation(captured, "partial").start()) {
            process.await(Duration.ofSeconds(10));
        }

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
        var invocation = invocation("echo");
        try (var monitor = Console.callWith(console, invocation::start)) {
            monitor.await(Duration.ofSeconds(10));
        }

        assertThat(console.stdOut(), is(""));
        assertThat(console.stdErr(), is("eof"));
    }

    @Test
    void testDrainsConcurrentChildren() throws Exception {
        var console = ConsoleRecorder.create(Console.quiet());
        var invocation = invocation(console, "short");
        try (var first = invocation.start();
             var second = invocation.start();
             var third = invocation.start();
             var fourth = invocation.start();
             var fifth = invocation.start();
             var sixth = invocation.start();
             var seventh = invocation.start();
             var eighth = invocation.start()) {
            for (var process : List.of(first, second, third, fourth, fifth, sixth, seventh, eighth)) {
                process.await(Duration.ofSeconds(10));
            }
        }
        assertThat(console.stdOut(), is("done".repeat(8)));
    }

    @Test
    void testDrainsShutdownOutput() throws Exception {
        var capture = ConsoleRecorder.create(Console.quiet());
        try (var monitor = invocation(capture, "shutdown-output").start()) {
            awaitOutput(capture, "ready");
            assertThat(capture.stdOut(), is("ready"));
            assertThat(monitor.isAlive(), is(true));
        }
        if (!System.getProperty("os.name").startsWith("Windows")) {
            assertThat(capture.stdErr(), is("shutdown é🙂"));
        }
    }

    @Test
    void testSignalsAllChildrenBeforeWaitingDuringShutdown() throws Exception {
        var capture = ConsoleRecorder.create(Console.quiet());
        try (var parent = invocation(capture, "shutdown-children").start()) {
            parent.await(Duration.ofSeconds(15));
        }
        assertThat(capture.stdOut().lines().toList(),
                   is(List.of("before first", "before second", "after first", "after second")));
    }

    @Test
    void testChildCanCloseStdin() throws Exception {
        var console = ConsoleRecorder.create(Console.quiet());
        try (var process = invocation(console, "close-input").start()) {
            process.await(Duration.ofSeconds(10));
        }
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
        try (var monitor = invocation(console, "short").start()) {
            var failure = assertThrows(IllegalStateException.class,
                                       () -> monitor.await(Duration.ofSeconds(10)));
            assertThat(failure.getCause().getMessage(), is("destination failed"));
        }
    }

    @Test
    void testDrainsShortLivedChildren() throws Exception {
        for (var i = 0; i < 20; i++) {
            var capture = ConsoleRecorder.create(Console.quiet());
            try (var process = invocation(capture, "short").start()) {
                process.await(Duration.ofSeconds(5));
            }
            assertThat(capture.stdOut(), is("done"));
        }
    }

    @Test
    void testBusyChildDoesNotStarveOthers() throws Exception {
        try (var busy = invocation(Console.quiet(), "busy").start();
             var quiet = invocation(Console.quiet(), "wait").start()) {
            for (var i = 0; i < 4; i++) {
                var capture = ConsoleRecorder.create(Console.quiet());
                try (var process = invocation(capture, "short").start()) {
                    process.await(Duration.ofSeconds(5));
                }
                assertThat(capture.stdOut(), is("done"));
            }
            assertThat(busy.isAlive(), is(true));
            assertThat(quiet.isAlive(), is(true));
        }
    }

    @Test
    void testDescendantDoesNotDelayExit() throws Exception {
        var parentOutput = ConsoleRecorder.create(Console.quiet());
        ProcessHandle descendant = null;
        try (var parent = invocation(parentOutput, "spawn").start()) {
            awaitOutput(parentOutput, "\n");
            var pid = parentOutput.stdOut().lines().findFirst().orElseThrow();
            descendant = ProcessHandle.of(Long.parseLong(pid)).orElseThrow();
            var otherOutput = ConsoleRecorder.create(Console.quiet());
            try (var other = invocation(otherOutput, "short").start()) {
                parent.await(Duration.ofSeconds(5));
                other.await(Duration.ofSeconds(5));
            }
            assertThat(descendant.isAlive(), is(true));
            assertThat(parentOutput.stdOut(), endsWith("final é🙂"));
            assertThat(parentOutput.stdErr(), is("final error"));
            assertThat(otherOutput.stdOut(), is("done"));
        } finally {
            if (descendant != null) {
                descendant.destroyForcibly();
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
            try (var process = invocation("echo").input(file).console(console).start()) {
                process.await(Duration.ofSeconds(5));
            }
            assertThat(console.stdOut(), is("file é🙂"));
            assertThat(console.stdErr(), is("eof"));
            var inherited = ConsoleRecorder.create(Console.builder().input(console.in()).build());
            try (var process = invocation("short").inheritInput().console(inherited).start()) {
                process.await(Duration.ofSeconds(5));
            }
            assertThat(inherited.stdOut(), is("done"));
        } finally {
            Files.delete(file);
        }
    }

    @Test
    void testDefaultStdinIsEof() throws Exception {
        var captured = ConsoleRecorder.create(Console.builder().input(unusedInput()).build());
        try (var process = invocation(captured, "echo").start()) {
            process.await(Duration.ofSeconds(5));
        }

        assertThat(captured.stdOut(), is(""));
        assertThat(captured.stdErr(), is("eof"));
    }

    @Test
    void testChildInheritsPromptRemainder() throws Exception {
        var remainder = "é🙂\nremaining".getBytes(UTF_8);
        var process = child("prompt-handoff").start();
        try (var stdout = process.getInputStream(); var stderr = process.getErrorStream()) {
            try (var stdin = process.getOutputStream()) {
                stdin.write("café\r\n".getBytes(WINDOWS_1252));
                stdin.write(remainder);
            }
            assertThat("Prompt child did not exit", process.waitFor(10, TimeUnit.SECONDS), is(true));
            var error = new String(stderr.readAllBytes(), UTF_8);
            assertThat(error, process.exitValue(), is(0));
            var expected = new ByteArrayOutputStream();
            expected.write(("café" + System.lineSeparator()).getBytes(WINDOWS_1252));
            expected.write(remainder);
            assertThat(stdout.readAllBytes(), is(expected.toByteArray()));
            assertThat(error, is("eof"));
        } finally {
            process.destroyForcibly();
        }
    }

    @Test
    void testClosesAdapterOnStartFailure() {
        var closed = new AtomicBoolean();
        var console = Console.builder().input(unusedInput()).build();
        var invocation = CommandInvocation.create("missing-process-monitor-command")
                .console(console).closeAfterOutput(() -> closed.set(true));
        assertThrows(IOException.class, invocation::start);
        assertThat(closed.get(), is(true));
    }

    @Test
    void testClosesAdapterOnPreparationFailure() {
        var closed = new AtomicBoolean();
        var invocation = JavaInvocation.create().closeAfterOutput(() -> closed.set(true));
        assertThrows(IllegalStateException.class, invocation::start);
        assertThat(closed.get(), is(true));
    }

    @Test
    void testCleansUpOnStderrFailure() throws Exception {
        var flushed = new AtomicBoolean();
        var destination = new ByteArrayOutputStream() {
            @Override
            public void flush() {
                flushed.set(true);
            }
        };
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
        var monitor = new ProcessMonitor(child("wait"), null, console, false, null, null, null, null);
        var failure = assertThrows(IllegalStateException.class, () -> monitor.start(null, null));
        assertThat(failure.getMessage(), is("stderr unavailable"));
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

    private static JavaInvocation invocation(Console console, String mode) {
        return invocation(mode).console(console);
    }

    private static JavaInvocation invocation(String mode) {
        return JavaInvocation.create()
                .executable(Path.of(System.getProperty("java.home"), "bin", "java"))
                .jvmArgs("-cp", System.getProperty("java.class.path"))
                .mainClass(Child.class.getName())
                .args(mode);
    }

    private static ProcessBuilder child(String mode) {
        return new ProcessBuilder(invocation(mode).prepare(Map.of()));
    }

    @Test
    void testMergedOutputAndFinalLine() throws Exception {
        var lines = new ArrayList<String>();
        try (var process = invocation("merged")
                .mergeError()
                .captureOutput()
                .outputLines((line, terminator) -> lines.add(line + terminator))
                .start()) {
            process.await(Duration.ofSeconds(10));
            assertThat(lines, is(List.of("stdout stderr")));
            assertThat(process.stdOut(), is("stdout stderr"));
            assertThat(process.stdErr(), is(""));
        }
    }

    @Test
    void testConsumesLineText() throws Exception {
        var output = new ArrayList<String>();
        var error = new ArrayList<String>();
        try (var process = invocation("line-charsets")
                .outputLines(line -> output.add(line))
                .errorLines(ISO_8859_1, line -> error.add(line))
                .start()) {
            process.await(Duration.ofSeconds(10));
        }
        assertThat(output, is(List.of("café", "last")));
        assertThat(error, is(List.of("café")));
    }

    @Test
    void testWaitForDrainedOutputAfterExit() throws Exception {
        try (var process = invocation("merged").console(Console.quiet()).captureOutput().start()) {
            assertThat(process.awaitExit(Duration.ofSeconds(10)), is(0));
            process.await(WaitStrategy.waitForOutput(0, "stdout"));
            assertThrows(ProcessInvocation.ProcessException.class,
                         () -> process.await(WaitStrategy.waitForOutput(process.plainOutput().length(), "stdout")));
        }
    }

    @Test
    void testRejectsInvalidTimeouts() {
        var invocation = invocation("wait");
        assertThrows(IllegalArgumentException.class, () -> invocation.timeout(Duration.ofNanos(-1)));
        assertThrows(ArithmeticException.class, () -> invocation.timeout(Duration.ofSeconds(Long.MAX_VALUE)));
    }

    @Test
    void testClosesTimedOutChild() {
        var failure = assertThrows(ProcessInvocation.ProcessTimeoutException.class, () -> {
            try (var process = invocation("wait").timeout(Duration.ofMillis(500)).start()) {
                process.await();
            }
        });
        assertThat(failure.process().isAlive(), is(false));
    }

    @SuppressWarnings("ALL")
    public static final class Child {
        public static void main(String[] args) throws Exception {
            switch (args[0]) {
                case "prompt-handoff":
                    System.setProperty("io.helidon.build.fast.streams", "true");
                    System.setProperty("stdin.encoding", WINDOWS_1252.name());
                    System.setProperty("stdout.encoding", WINDOWS_1252.name());
                    Console.global().out().println(Console.global().in().readLine());
                    Console.global().out().flush();
                    try (var process = invocation("echo").inheritInput().start()) {
                        process.await(Duration.ofSeconds(5));
                    }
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
                case "shutdown-children":
                    try (var first = shutdownChild("first").start();
                         var second = shutdownChild("second").start()) {
                        var ready = WaitStrategy.waitForOutput(0, "ready");
                        first.await(ready, Duration.ofSeconds(5));
                        second.await(ready, Duration.ofSeconds(5));
                        System.exit(0);
                    }
                    break;
                case "close-input":
                    System.in.close();
                    System.out.print("closed");
                    Thread.sleep(200);
                    break;
                case "merged":
                    System.out.print("stdout ");
                    System.out.flush();
                    System.err.print("stderr");
                    break;
                case "short":
                    System.out.print("done");
                    break;
                case "line":
                    System.out.println("done");
                    break;
                case "line-charsets":
                    System.out.write("café\r\nlast".getBytes(UTF_8));
                    System.err.write("café\n".getBytes(ISO_8859_1));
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

        private static JavaInvocation shutdownChild(String name) {
            return invocation(Console.quiet(), "shutdown-output")
                    .captureOutput()
                    .beforeShutdown(() -> System.out.println("before " + name))
                    .afterShutdown(() -> System.out.println("after " + name));
        }
    }
}
