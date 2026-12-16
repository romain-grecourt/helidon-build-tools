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
package io.helidon.build.devloop;

import java.io.OutputStream;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildLoopConsoleTest {
    @TempDir
    Path directory;

    @Test
    void startDetachesAmbientConsoleAcrossAsyncOperationsAndFailureCallbacks() throws Exception {
        Console captured = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        Console receiving = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        BuildMonitor monitor = new TestMonitor(0) {
            @Override
            public void onStarted() {
                Console.global().out().println("started");
            }

            @Override
            public void onLoopFail(int cycle, Throwable error) {
                Console.global().out().println("failed");
            }

            @Override
            public void onStopped() {
                Console.global().out().println("stopped");
            }
        };
        BuildLoop loop = loop(monitor);
        try (Console.Binding ignored = Console.bind(captured)) {
            loop.start();
        }
        try (Console.Binding ignored = Console.bind(receiving)) {
            assertTrue(loop.waitForStopped(5, TimeUnit.SECONDS));
        }
        assertEquals("started" + System.lineSeparator() + "failed" + System.lineSeparator()
                + "stopped" + System.lineSeparator(), captured.recorder().output());
        assertEquals("", receiving.recorder().output());
    }

    @Test
    void explicitLoggerSurvivesWorkerFailureAndStopCallbacks() throws Exception {
        Console channels = Console.builder().recorder(ConsoleRecorder.create()).build();
        Console diagnostics = Console.builder().recorder(ConsoleRecorder.create()).build();
        Logger backend = Logger.create(diagnostics.out().printStream(), diagnostics.err().printStream(),
                Level.DEBUG, diagnostics.ansi());
        BuildMonitor monitor = new TestMonitor(0) {
            @Override
            public void onStarted() {
                Logger.global().info("started");
            }

            @Override
            public void onLoopFail(int cycle, Throwable error) {
                Logger.global().warn("failed");
            }

            @Override
            public void onStopped() {
                Logger.global().info("stopped");
            }
        };
        BuildLoop loop = loop(monitor);
        try (Console.Binding io = Console.bind(channels);
             Logger.Binding logging = Logger.bind(backend)) {
            loop.start();
        }
        assertTrue(loop.waitForStopped(5, TimeUnit.SECONDS));
        assertEquals("started" + System.lineSeparator() + "WARNING: failed" + System.lineSeparator()
                + "stopped" + System.lineSeparator(), diagnostics.recorder().output());
        assertEquals("", channels.recorder().output());
    }

    @Test
    void unboundWorkerSeesChangesToTheSharedDefaultLevel() throws Exception {
        Level saved = Logger.global().level();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        AtomicReference<Level> observed = new AtomicReference<>();
        BuildMonitor monitor = new TestMonitor(0) {
            @Override
            public void onStarted() {
                entered.countDown();
                try {
                    assertTrue(resume.await(5, TimeUnit.SECONDS));
                    observed.set(Logger.global().level());
                    Logger.global().level(Level.ERROR);
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
        };
        BuildLoop loop = loop(monitor);
        try {
            Logger.global().level(Level.DEBUG);
            loop.start();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Logger.global().level(Level.WARN);
            resume.countDown();
            assertTrue(loop.waitForStopped(5, TimeUnit.SECONDS));
            assertEquals(Level.WARN, observed.get());
            assertEquals(Level.ERROR, Logger.global().level());
        } finally {
            resume.countDown();
            Logger.global().level(saved);
        }
    }

    @Test
    void executorCleanupUsesCapturedConsoleBeforeStopNotificationEvenWhenCleanupFails() throws Exception {
        Console captured = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        AtomicInteger closes = new AtomicInteger();
        AtomicInteger closesAtStop = new AtomicInteger();
        AtomicReference<Throwable> cleanupFailure = new AtomicReference<>();
        BuildMonitor monitor = new TestMonitor(0) {
            @Override
            public void onStarted() {
            }

            @Override
            public void onLoopFail(int cycle, Throwable error) {
                cleanupFailure.set(error);
            }

            @Override
            public void onStopped() {
                closesAtStop.set(closes.get());
            }
        };
        BuildLoop loop = loop(monitor, () -> {
            closes.incrementAndGet();
            Console.global().out().println("closed");
            throw new IllegalStateException("cleanup failed");
        });
        try (Console.Binding ignored = Console.bind(captured)) {
            loop.start();
        }
        assertTrue(loop.waitForStopped(5, TimeUnit.SECONDS));
        assertEquals(1, closes.get());
        assertEquals(1, closesAtStop.get());
        assertEquals("cleanup failed", cleanupFailure.get().getMessage());
        assertEquals("closed" + System.lineSeparator(), captured.recorder().output());
    }

    private BuildLoop loop(BuildMonitor monitor) throws Exception {
        return loop(monitor, () -> { });
    }

    private BuildLoop loop(BuildMonitor monitor, Runnable cleanup) {
        BuildExecutor executor = new BuildExecutor(directory, monitor) {
            @Override
            public boolean willFork() {
                return false;
            }

            @Override
            public void execute(String... args) {
            }

            @Override
            public void close() {
                cleanup.run();
            }
        };
        ProjectSupplier supplier = new ProjectSupplier() {
            @Override
            public Project newProject(BuildExecutor executor, boolean clean, boolean skip, int cycle) {
                throw new IllegalStateException("stop this test loop");
            }

            @Override
            public boolean hasChanges(Path path, FileTime time) {
                return false;
            }

            @Override
            public Optional<FileTime> changedSince(Path path, FileTime time) {
                return Optional.empty();
            }

            @Override
            public String buildFileName() {
                return "pom.xml";
            }
        };
        return BuildLoop.builder().buildExecutor(executor).projectSupplier(supplier).build();
    }

    private static Console quiet() {
        return Console.builder()
                .input(ConsoleInput.empty())
                .output(OutputStream.nullOutputStream())
                .error(OutputStream.nullOutputStream())
                .ansi(false)
                .build();
    }
}
