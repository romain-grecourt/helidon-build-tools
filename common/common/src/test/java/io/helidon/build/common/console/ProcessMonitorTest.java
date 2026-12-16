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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessMonitorTest {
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
    void pumpsPartialOutputBeforeExitAndFinalizesTheOwnedAdapterAtEof() throws Exception {
        Console destination = Console.builder().from(quiet()).recorder(ConsoleRecorder.create()).build();
        OutputStream err = OutputStreams.lines(destination.err().outputStream(), line -> true, line -> "[" + line + "]");
        Console adapted = Console.builder().from(destination).recorder(ConsoleRecorder.empty()).error(err).build();
        ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(child("partial")).console(adapted)
                .closeAfterOutput(err).build().start();
        awaitOutputForRecorder(destination.recorder());
        assertEquals("partial", destination.recorder().stdOut());
        assertTrue(monitor.isAlive());
        monitor.waitForCompletion(10, TimeUnit.SECONDS);
        assertEquals("partial complete", destination.recorder().stdOut());
        assertEquals("[é🙂]\r\n[]\n[last]", destination.recorder().stdErr());
        destination.err().print(" open");
        assertEquals("[é🙂]\r\n[]\n[last] open", destination.recorder().stdErr());
    }

    private static void awaitOutputForRecorder(ConsoleRecorder recorder) throws InterruptedException {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!recorder.stdOut().contains("partial") && System.nanoTime() < end) {
            Thread.sleep(5);
        }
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
        OutputStream out = OutputStreams.lines(original.out().outputStream(), line -> {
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
        }, line -> line);
        Console adapted = Console.builder().from(original).recorder(ConsoleRecorder.empty()).output(out).build();
        ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(child("line")).console(Console.global())
                .closeAfterOutput(out).build();
        Logger logger = Logger.create(original.out().printStream(), original.err().printStream(), Level.INFO, original.ansi());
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
    void concurrentMonitorsShareTheOutputThread() throws Exception {
        Console console = Console.builder()
                .from(quiet())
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
                .recorder(ConsoleRecorder.create())
                .build();
        ProcessMonitor monitor = monitor(console, "close-input").execute(10, TimeUnit.SECONDS);
        assertEquals("closed", monitor.stdOut());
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
                    .input(unusedInput())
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
    void defaultAndExplicitInputRedirectsUseNoJavaHelpers() throws Exception {
        for (ProcessBuilder.Redirect redirect : List.of(ProcessBuilder.Redirect.PIPE, ProcessBuilder.Redirect.INHERIT)) {
            Console console = Console.builder().from(quiet()).input(unusedInput()).recorder(ConsoleRecorder.create()).build();
            ProcessBuilder builder = child("pid-wait").redirectInput(redirect);
            ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(builder).console(console).build().start();
            try {
                awaitOutput(monitor, "\n");
                long pid = Long.parseLong(monitor.stdOut().strip());
                assertFalse(Thread.getAllStackTraces().keySet().stream()
                        .anyMatch(thread -> thread.getName().equals("process-input-" + pid)));
                assertEquals(redirect == ProcessBuilder.Redirect.PIPE ? ProcessBuilder.Redirect.Type.READ : redirect.type(),
                             builder.redirectInput().type());
            } finally {
                monitor.stop();
            }
        }
        ProcessMonitor eof = monitor(Console.builder().from(quiet()).recorder(ConsoleRecorder.create()).build(), "echo")
                .execute(5, TimeUnit.SECONDS);
        assertEquals("", eof.stdOut());
        assertEquals("eof", eof.stdErr());
    }

    @Test
    void inheritedChildCanReadBytesAfterTheParentPrompt() throws Exception {
        Path file = Files.createTempFile("process-input", ".txt");
        try {
            Files.writeString(file, "answer\r\né🙂\nremaining", UTF_8);
            Console console = Console.builder().from(quiet()).recorder(ConsoleRecorder.create()).build();
            ProcessMonitor monitor = ProcessMonitor.builder()
                    .processBuilder(child("prompt-handoff").redirectInput(file.toFile()))
                    .console(console)
                    .build()
                    .execute(10, TimeUnit.SECONDS);
            assertEquals("answer\né🙂\nremaining", monitor.stdOut().replace("\r\n", "\n"));
            assertEquals("eof", monitor.stdErr());
        } finally {
            Files.delete(file);
        }
    }

    @Test
    void startupFailureClosesTheOwnedOutputAdapter() {
        AtomicBoolean closed = new AtomicBoolean();
        Console console = Console.builder().from(quiet()).input(unusedInput()).build();
        ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(new ProcessBuilder("missing-process-monitor-command"))
                .console(console).closeAfterOutput(() -> closed.set(true)).build();
        assertThrows(IOException.class, monitor::start);
        assertTrue(closed.get());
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
        ProducerOutput() {
            super(OutputStream.nullOutputStream(), null, ConsoleRecorder.empty());
        }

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

    private static ConsoleInput unusedInput() {
        return ConsoleInput.create(new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("process must use a native input redirect");
            }
        });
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
