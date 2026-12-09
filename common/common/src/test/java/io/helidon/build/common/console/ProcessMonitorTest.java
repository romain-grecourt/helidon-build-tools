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
package io.helidon.build.common.console;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessMonitorTest {
    @Test
    void forwardsUnicodeInputAndClosesChildInputAtSourceEof() throws Exception {
        Console console = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        Console input = Console.builder()
                .from(console)
                .input(new ByteArrayInputStream("é🙂\r\nlast".getBytes(UTF_8)))
                .build();
        ProcessMonitor monitor = monitor(input, "echo").execute(10, TimeUnit.SECONDS);
        assertEquals("é🙂\r\nlast", monitor.stdOut());
        assertEquals("eof", monitor.stdErr());
        assertEquals("é🙂\r\nlast", console.recorder().stdOut());
    }

    @Test
    void alreadyExitedFailureStillDrainsLargeOutputAndChecksExitStatus() throws Exception {
        ProcessMonitor monitor = monitor(Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build(), "fail").start();
        while (monitor.isAlive()) {
            Thread.sleep(5);
        }
        ProcessMonitor.ProcessFailedException failure = assertThrows(ProcessMonitor.ProcessFailedException.class,
                () -> monitor.waitForCompletion(10, TimeUnit.SECONDS));
        assertTrue(failure.getMessage().contains("exit code 17"));
        assertEquals("x".repeat(131_071) + "é🙂", monitor.stdOut());
        assertEquals("final error", monitor.stdErr());
    }

    @Test
    void pumpsPartialOutputBeforeExitAndRetainsSharedAdapterStateAtEof() throws Exception {
        Console destination = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        Console adapted = Console.builder()
                .from(destination)
                .error(destination.err().lines(line -> true, line -> "[" + line + "]"))
                .build();
        ProcessMonitor monitor = monitor(adapted, "partial").start();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!destination.recorder().stdOut().contains("partial") && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertEquals("partial", destination.recorder().stdOut());
        assertTrue(monitor.isAlive());
        monitor.waitForCompletion(10, TimeUnit.SECONDS);
        assertEquals("partial complete", destination.recorder().stdOut());
        assertEquals("[é🙂]\r\n[]\n", destination.recorder().stdErr());
        adapted.err().println();
        assertEquals("[é🙂]\r\n[]\n[last]" + System.lineSeparator(), destination.recorder().stdErr());
    }

    @Test
    void startDetachesBindingAndMonitorCallbacksUseTheOriginalContext() throws Exception {
        Console original = Console.builder()
                .from(quiet())
                .ansi(true)
                .recorder(ConsoleRecorder.create())
                .build();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        Console adapted = Console.builder()
                .from(original)
                .output(original.out().lines(line -> {
                    if (line.equals("done")) {
                        entered.countDown();
                        try {
                            assertTrue(resume.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            throw new IllegalStateException(e);
                        }
                        Logger.global().debug("callback");
                    }
                    return true;
                }, line -> line))
                .build();
        ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(child("line")).console(Console.global()).build();
        Logger logger = Logger.create(original, Level.INFO);
        try (Console.Binding ignored = Console.bind(adapted);
             Logger.Binding logging = Logger.bind(logger)) {
            monitor.start();
        }
        Console other = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            logger.level(Level.DEBUG);
            try (Console.Binding ignored = Console.bind(other)) {
                assertTrue(monitor.console().ansi());
                resume.countDown();
                monitor.waitForCompletion(10, TimeUnit.SECONDS);
            }
        } finally {
            resume.countDown();
        }
        assertTrue(original.recorder().stdOut().contains("callback"));
        assertTrue(original.recorder().stdOut().contains("done"));
        assertEquals("", other.recorder().output());
    }

    @Test
    void concurrentMonitorsShareTheOutputThreadAndCoordinateOneInputSource() throws Exception {
        Console console = Console.builder()
                .from(quiet())
                .input(InputStream.nullInputStream())
                .recorder(ConsoleRecorder.create())
                .build();
        List<ProcessMonitor> monitors = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            monitors.add(monitor(console, "short").start());
        }
        for (ProcessMonitor monitor : monitors) {
            monitor.waitForCompletion(10, TimeUnit.SECONDS);
        }
        assertEquals("done".repeat(8), console.recorder().stdOut());
    }

    @Test
    void cancellationReleasesBlockedSourceAndRetainsLateInput() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        InputStream source = new InputStream() {
            @Override
            public int read() throws IOException {
                entered.countDown();
                try {
                    if (!release.await(10, TimeUnit.SECONDS)) {
                        throw new IOException("test timed out");
                    }
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                return 42;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                bytes[offset] = (byte) read();
                return 1;
            }

            @Override
            public void close() {
                throw new AssertionError("borrowed source closed");
            }
        };
        Console console = Console.builder()
                .from(quiet())
                .input(source)
                .build();
        ProcessMonitor monitor = monitor(console, "wait").start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(3), monitor::stop);
            assertFalse(monitor.isAlive());
        } finally {
            release.countDown();
        }
        assertEquals(42, console.in().read());
    }

    @Test
    void cancellationDrainsOutputFromChildShutdownHooks() throws Exception {
        ProcessMonitor monitor = monitor(Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build(), "shutdown-output").start();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!monitor.stdOut().contains("ready") && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertEquals("ready", monitor.stdOut());
        monitor.stop();
        if (!System.getProperty("os.name").startsWith("Windows")) {
            assertEquals("shutdown é🙂", monitor.stdErr());
        }
    }

    @Test
    void aChildCanCloseStdinBeforeExitingWithoutBeingCancelled() throws Exception {
        Console console = Console.builder()
                .from(quiet())
                .input(new ByteArrayInputStream(new byte[1_048_576]))
                .recorder(ConsoleRecorder.create())
                .build();
        ProcessMonitor monitor = monitor(console, "close-input").execute(10, TimeUnit.SECONDS);
        assertEquals("closed", monitor.stdOut());
    }

    @Test
    void sourceInputFailuresAreSurfacedAfterChildCleanup() throws Exception {
        for (boolean observed : new boolean[]{false, true}) {
            Console console = Console.builder()
                    .from(quiet())
                    .input(new InputStream() {
                        @Override
                        public int read() throws IOException {
                            throw new IOException("source failed");
                        }
                    })
                    .build();
            if (observed) {
                assertThrows(IOException.class, console.in()::read);
            }
            assertFalse(console.in().exhausted());
            ProcessMonitor monitor = monitor(console, "wait").start();
            IllegalStateException failure = assertThrows(IllegalStateException.class,
                    () -> monitor.waitForCompletion(10, TimeUnit.SECONDS));
            assertEquals("source failed", failure.getCause().getMessage());
            assertFalse(monitor.isAlive());
        }
    }

    @Test
    void pipeDestinationFailuresAreSurfaced() throws Exception {
        Console console = Console.builder()
                .from(quiet())
                .output(new OutputStream() {
                    @Override
                    public void write(int value) throws IOException {
                        throw new IOException("destination failed");
                    }
                })
                .build();
        ProcessMonitor monitor = monitor(console, "short").start();
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> monitor.waitForCompletion(10, TimeUnit.SECONDS));
        assertEquals("destination failed", failure.getCause().getMessage());
    }

    @Test
    void rapidChildrenWakeAnOtherwiseIdleWorker() throws Exception {
        for (int i = 0; i < 20; i++) {
            ProcessMonitor monitor = monitor(Console.builder()
                    .from(quiet())
                    .recorder(ConsoleRecorder.create())
                    .build(), "short").execute(5, TimeUnit.SECONDS);
            assertEquals("done", monitor.stdOut());
        }
    }

    @Test
    void aBusyChildGivesQuietAndNewChildrenATurn() throws Exception {
        ProcessMonitor busy = monitor(quiet(), "busy").start();
        ProcessMonitor quiet = monitor(quiet(), "wait").start();
        try {
            for (int i = 0; i < 4; i++) {
                ProcessMonitor shortChild = monitor(Console.builder()
                        .from(quiet())
                        .recorder(ConsoleRecorder.create())
                        .build(), "short").execute(5, TimeUnit.SECONDS);
                assertEquals("done", shortChild.stdOut());
            }
            assertTrue(busy.isAlive());
            assertTrue(quiet.isAlive());
        } finally {
            busy.stop();
            quiet.stop();
        }
    }

    @Test
    void inheritedDescendantHandlesDoNotDelayEitherChildsCompletion() throws Exception {
        ProcessMonitor parent = monitor(Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build(), "spawn").start();
        ProcessHandle descendant = null;
        try {
            awaitOutput(parent, "\n");
            descendant = ProcessHandle.of(Long.parseLong(parent.stdOut().split("\n")[0])).orElseThrow();
            ProcessMonitor other = monitor(Console.builder()
                    .from(quiet())
                    .recorder(ConsoleRecorder.create())
                    .build(), "short").start();
            parent.waitForCompletion(5, TimeUnit.SECONDS);
            other.waitForCompletion(5, TimeUnit.SECONDS);
            assertTrue(descendant.isAlive());
            assertTrue(parent.stdOut().endsWith("final é🙂"));
            assertEquals("final error", parent.stdErr());
            assertEquals("done", other.stdOut());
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
    void explicitFileRedirectWinsAndUsesNoConsoleInput() throws Exception {
        Path file = Files.createTempFile("process-input", ".txt");
        try {
            Files.writeString(file, "file é🙂", UTF_8);
            Console console = Console.builder()
                    .from(quiet())
                    .input(new UnusedInput() {
                        @Override
                        public boolean inheritable() {
                            throw new AssertionError("explicit redirect must win");
                        }

                        @Override
                        public boolean exhausted() {
                            throw new AssertionError("explicit redirect must win");
                        }
                    })
                    .recorder(ConsoleRecorder.create())
                    .build();
            ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(child("echo").redirectInput(file.toFile()))
                    .console(console).build().execute(5, TimeUnit.SECONDS);
            assertEquals("file é🙂", monitor.stdOut());
            assertEquals("eof", monitor.stdErr());
            ProcessMonitor inherited = ProcessMonitor.builder()
                    .processBuilder(child("short").redirectInput(ProcessBuilder.Redirect.INHERIT))
                    .console(Console.builder()
                            .from(quiet())
                            .input(console.in())
                            .recorder(ConsoleRecorder.create())
                            .build())
                    .build().execute(5, TimeUnit.SECONDS);
            assertEquals("done", inherited.stdOut());
        } finally {
            Files.delete(file);
        }
    }

    @Test
    void inheritedAndExhaustedInputUseNoJavaInputHelpers() throws Exception {
        ConsoleInput inheritable = new UnusedInput() {
            @Override
            public boolean inheritable() {
                return true;
            }

            @Override
            public boolean exhausted() {
                throw new AssertionError("inheritance must be selected first");
            }
        };
        ConsoleInput acquiredEmpty = ConsoleInput.empty();
        try (InputStream ignored = acquiredEmpty.stream()) {
            assertTrue(acquiredEmpty.exhausted());
        }
        ConsoleInput observedEof = Console.builder()
                .from(quiet())
                .input(InputStream.nullInputStream())
                .build().in();
        assertFalse(observedEof.exhausted());
        assertEquals(-1, observedEof.read());
        assertTrue(observedEof.exhausted());
        ConsoleInput[] inputs = {inheritable, ConsoleInput.empty(), acquiredEmpty, observedEof};
        for (ConsoleInput input : inputs) {
            Console console = Console.builder()
                    .from(quiet())
                    .input(input)
                    .recorder(ConsoleRecorder.create())
                    .build();
            ProcessBuilder builder = child("pid-wait");
            ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(builder).console(console).build().start();
            try {
                awaitOutput(monitor, "\n");
                long pid = Long.parseLong(monitor.stdOut().strip());
                assertFalse(Thread.getAllStackTraces().keySet().stream()
                        .anyMatch(thread -> thread.getName().equals("process-input-" + pid)));
                assertEquals(input.inheritable(), monitor.console().in().inheritable());
                assertEquals(input.inheritable() ? ProcessBuilder.Redirect.Type.INHERIT : ProcessBuilder.Redirect.Type.READ,
                        builder.redirectInput().type());
            } finally {
                monitor.stop();
            }
        }
        assertEquals("", monitor(Console.builder()
                .from(quiet())
                .input(ConsoleInput.empty())
                .recorder(ConsoleRecorder.create())
                .build(), "echo")
                .execute(5, TimeUnit.SECONDS).stdOut());
    }

    @Test
    void previouslyBufferedInputKeepsPendingBytesForTheChild() throws Exception {
        Console console = Console.builder()
                .from(quiet())
                .input(new ByteArrayInputStream("first\r\né🙂".getBytes(UTF_8)))
                .recorder(ConsoleRecorder.create())
                .build();
        assertEquals("first", console.in().readLine());
        assertFalse(console.in().inheritable());
        assertFalse(console.in().exhausted());
        assertEquals("é🙂", monitor(console, "echo").execute(5, TimeUnit.SECONDS).stdOut());
    }

    @Test
    void startupFailureReleasesInputAndDoesNotReadTheBorrowedSource() {
        AtomicBoolean closed = new AtomicBoolean();
        AtomicInteger read = new AtomicInteger();
        ConsoleInput input = new UnusedInput() {
            @Override
            public InputStream stream() {
                return new InputStream() {
                    @Override
                    public int read() {
                        read.incrementAndGet();
                        return -1;
                    }

                    @Override
                    public void close() {
                        closed.set(true);
                    }
                };
            }
        };
        Console console = Console.builder()
                .from(quiet())
                .input(input)
                .build();
        ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(new ProcessBuilder("missing-process-monitor-command"))
                .console(console).build();
        assertThrows(IOException.class, monitor::start);
        assertTrue(closed.get());
        assertEquals(0, read.get());
    }

    @Test
    void inputForwardingBindsTheConsoleThroughConsumerCleanup() throws Exception {
        Console source = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        CompletableFuture<ConsoleRecorder> reading = new CompletableFuture<>();
        CompletableFuture<ConsoleRecorder> closed = new CompletableFuture<>();
        ConsoleInput input = new UnusedInput() {
            @Override
            public InputStream stream() {
                return new InputStream() {
                    @Override
                    public int read() {
                        reading.complete(Console.global().recorder());
                        return -1;
                    }

                    @Override
                    public void close() {
                        closed.complete(Console.global().recorder());
                    }
                };
            }
        };
        monitor(Console.builder()
                .from(source)
                .input(input)
                .build(), "echo").execute(5, TimeUnit.SECONDS);
        assertSame(source.recorder(), reading.get(5, TimeUnit.SECONDS));
        assertSame(source.recorder(), closed.get(5, TimeUnit.SECONDS));
    }

    @Test
    void producerStartupFailureClosesEarlierProducerAndTerminatesTheChild() throws Exception {
        AtomicBoolean closed = new AtomicBoolean();
        ConsoleOutput output = new ProducerOutput() {
            @Override
            public OutputStream outputStream() {
                return new OutputStream() {
                    @Override
                    public void write(int value) {
                    }

                    @Override
                    public void close() {
                        closed.set(true);
                    }
                };
            }
        };
        ConsoleOutput error = new ProducerOutput() {
            @Override
            public OutputStream outputStream() {
                throw new IllegalStateException("producer failed");
            }
        };
        Console context = quiet();
        Console console = new Console() {
            @Override
            public ConsoleInput in() {
                return context.in();
            }

            @Override
            public ConsoleOutput out() {
                return output;
            }

            @Override
            public ConsoleOutput err() {
                return error;
            }

            @Override
            public ConsoleRecorder recorder() {
                return context.recorder();
            }

            @Override
            public boolean ansi() {
                return false;
            }

            @Override
            public Console detach() {
                return this;
            }
        };
        ProcessMonitor monitor = monitor(console, "wait");
        assertEquals("producer failed", assertThrows(IllegalStateException.class, monitor::start).getMessage());
        assertTrue(closed.get());
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (monitor.isAlive() && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertFalse(monitor.isAlive());
    }

    private static void awaitOutput(ProcessMonitor monitor, String text) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!monitor.stdOut().contains(text) && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertTrue(monitor.stdOut().contains(text), monitor::stdOut);
    }

    private abstract static class ProducerOutput extends ConsoleOutput {
        @Override
        public void print(String text) {
        }

        @Override
        public void render(String text) {
        }

        @Override
        public void renderLine(String text) {
        }

        @Override
        public void flush() {
        }
    }

    private static class UnusedInput extends ConsoleInput {
        @Override
        public int read() {
            throw new AssertionError("native input must not use a broker");
        }

        @Override
        public int read(byte[] bytes, int offset, int length) {
            throw new AssertionError("native input must not use a broker");
        }

        @Override
        public String readLine() {
            throw new AssertionError("native input must not use a broker");
        }

        @Override
        public InputStream stream() {
            throw new AssertionError("native input must not acquire a Java consumer");
        }
    }

    private static ProcessMonitor monitor(Console console, String mode) {
        return ProcessMonitor.builder().processBuilder(child(mode)).console(console).build();
    }

    private static ProcessBuilder child(String mode) {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Child.class.getName(), mode);
    }

    private static Console quiet() {
        return Console.builder()
                .input(ConsoleInput.empty())
                .output(OutputStream.nullOutputStream())
                .error(OutputStream.nullOutputStream())
                .ansi(false)
                .build();
    }

    public static final class Child {
        public static void main(String[] args) throws Exception {
            switch (args[0]) {
                case "echo":
                    System.out.write(System.in.readAllBytes());
                    System.out.flush();
                    System.err.print("eof");
                    break;
                case "fail":
                    System.out.print("x".repeat(131_071) + "é🙂");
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
                    for (byte value : "é🙂\r\n\nlast".getBytes(UTF_8)) {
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
                case "pid-wait":
                    System.out.println(ProcessHandle.current().pid());
                    System.out.flush();
                    Thread.sleep(60_000);
                    break;
                case "spawn":
                    Process descendant = child("wait").inheritIO().start();
                    System.out.println(descendant.pid());
                    System.out.print("final é🙂");
                    System.err.print("final error");
                    break;
                case "busy":
                    byte[] bytes = new byte[8192];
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
