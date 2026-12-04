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

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.helidon.build.common.console.Console;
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
        Console captured = quiet().recording();
        Console receiving = quiet().recording();
        BuildMonitor monitor = new TestMonitor(0) {
            @Override
            public void onStarted() {
                Logger.global().info("started");
            }

            @Override
            public void onLoopFail(int cycle, Throwable error) {
                Logger.global().info("failed");
            }

            @Override
            public void onStopped() {
                Logger.global().info("stopped");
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
    void unboundStartKeepsFollowingMutableFallbackOnTheLoopThread() throws Exception {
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
                } catch (InterruptedException e) {
                    throw new IllegalStateException(e);
                }
            }
        };
        BuildLoop loop = loop(monitor);
        try {
            loop.start();
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            Logger.global().level(Level.WARN);
            resume.countDown();
            assertTrue(loop.waitForStopped(5, TimeUnit.SECONDS));
            assertEquals(Level.WARN, observed.get());
        } finally {
            resume.countDown();
            Logger.global().level(saved);
        }
    }

    private BuildLoop loop(BuildMonitor monitor) throws Exception {
        BuildExecutor executor = new BuildExecutor(directory, monitor) {
            @Override
            public boolean willFork() {
                return false;
            }

            @Override
            public void execute(String... args) {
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
        return Console.builder().input(InputStream.nullInputStream()).output(OutputStream.nullOutputStream())
                .error(OutputStream.nullOutputStream()).ansi(false).level(Level.INFO).build();
    }
}
