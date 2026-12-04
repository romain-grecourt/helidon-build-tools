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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessMonitorTest {
    @Test
    void forwardsUnicodeInputAndClosesChildInputAtSourceEof() throws Exception {
        Console console = quiet().recording();
        Console input = Console.builder(console).input(new ByteArrayInputStream("é🙂\r\nlast".getBytes(UTF_8))).build();
        ProcessMonitor monitor = monitor(input, "echo").execute(10, TimeUnit.SECONDS);
        assertEquals("é🙂\r\nlast", monitor.stdOut());
        assertEquals("eof", monitor.stdErr());
        assertEquals("é🙂\r\nlast", console.recorder().stdOut());
    }

    @Test
    void alreadyExitedFailureStillDrainsLargeOutputAndChecksExitStatus() throws Exception {
        ProcessMonitor monitor = monitor(quiet().recording(), "fail").start();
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
    void pumpsPartialOutputBeforeExitAndFinalizesAdaptersAtEof() throws Exception {
        Console destination = quiet().recording();
        Console adapted = Console.builder(destination).error(destination.err().lines(line -> true, line -> "[" + line + "]"))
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
        assertEquals("[é🙂]\r\n[]\n[last]", destination.recorder().stdErr());
    }

    @Test
    void startDetachesBindingAndMonitorCallbacksUseTheOriginalContext() throws Exception {
        Console original = Console.builder(quiet()).level(Level.DEBUG).build().recording();
        Console adapted = Console.builder(original).output(original.out().lines(line -> {
            if (line.equals("done")) {
                Logger.global().info("callback");
            }
            return true;
        }, line -> line)).build();
        ProcessMonitor monitor = ProcessMonitor.builder().processBuilder(child("short")).console(Console.global()).build();
        try (Console.Binding ignored = Console.bind(adapted)) {
            monitor.start();
        }
        Console other = quiet().recording();
        try (Console.Binding ignored = Console.bind(other)) {
            monitor.waitForCompletion(10, TimeUnit.SECONDS);
        }
        assertTrue(original.recorder().stdOut().contains("callback"));
        assertTrue(original.recorder().stdOut().contains("done"));
        assertEquals("", other.recorder().output());
    }

    @Test
    void concurrentMonitorsShareTheOutputThreadAndCoordinateOneInputSource() throws Exception {
        Console console = quiet().recording();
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
        Console console = Console.builder(quiet()).input(source).build();
        ProcessMonitor monitor = monitor(console, "wait").start();
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        try {
            assertTimeoutPreemptively(Duration.ofSeconds(3), monitor::stop);
            assertFalse(monitor.isAlive());
        } finally {
            release.countDown();
        }
        assertEquals(42, console.in().raw().read());
    }

    @Test
    void cancellationDrainsOutputFromChildShutdownHooks() throws Exception {
        ProcessMonitor monitor = monitor(quiet().recording(), "shutdown-output").start();
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!monitor.stdOut().contains("ready") && System.nanoTime() < end) {
            Thread.sleep(5);
        }
        assertEquals("ready", monitor.stdOut());
        monitor.stop();
        assertEquals("shutdown é🙂", monitor.stdErr());
    }

    @Test
    void aChildCanCloseStdinBeforeExitingWithoutBeingCancelled() throws Exception {
        Console console = Console.builder(quiet()).input(new ByteArrayInputStream(new byte[1_048_576])).build().recording();
        ProcessMonitor monitor = monitor(console, "close-input").execute(10, TimeUnit.SECONDS);
        assertEquals("closed", monitor.stdOut());
    }

    @Test
    void sourceInputFailuresAreSurfacedAfterChildCleanup() throws Exception {
        Console console = Console.builder(quiet()).input(new InputStream() {
            @Override
            public int read() throws IOException {
                throw new IOException("source failed");
            }
        }).build();
        ProcessMonitor monitor = monitor(console, "wait").start();
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> monitor.waitForCompletion(10, TimeUnit.SECONDS));
        assertEquals("source failed", failure.getCause().getMessage());
        assertFalse(monitor.isAlive());
    }

    @Test
    void pipeDestinationFailuresAreSurfaced() throws Exception {
        Console console = Console.builder(quiet()).output(new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw new IOException("destination failed");
            }
        }).build();
        ProcessMonitor monitor = monitor(console, "short").start();
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> monitor.waitForCompletion(10, TimeUnit.SECONDS));
        assertEquals("destination failed", failure.getCause().getMessage());
    }

    private static ProcessMonitor monitor(Console console, String mode) {
        return ProcessMonitor.builder().processBuilder(child(mode)).console(console).build();
    }

    private static ProcessBuilder child(String mode) {
        return new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", System.getProperty("java.class.path"), Child.class.getName(), mode);
    }

    private static Console quiet() {
        return Console.builder().input(InputStream.nullInputStream()).output(OutputStream.nullOutputStream())
                .error(OutputStream.nullOutputStream()).ansi(false).level(Level.INFO).build();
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
                case "wait":
                    Thread.sleep(60_000);
                    break;
                default:
                    throw new IllegalArgumentException(args[0]);
            }
        }
    }
}
