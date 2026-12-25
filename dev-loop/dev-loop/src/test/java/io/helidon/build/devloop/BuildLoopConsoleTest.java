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

import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import io.helidon.build.common.Ambient;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

class BuildLoopConsoleTest {
    private static final Console CONSOLE = Console.global();
    private static final Logger LOGGER = Logger.global();

    @TempDir
    Path directory;

    @Test
    void testCallbacksKeepConsole() throws Exception {
        var captured = ConsoleRecorder.create(Console.quiet());
        var receiving = ConsoleRecorder.create(Console.quiet());
        var monitor = new TestMonitor(0) {
            @Override
            public void onStarted() {
                CONSOLE.out().println("started");
            }

            @Override
            public void onCycleStart(int cycle) {
            }

            @Override
            public void onLoopFail(int cycle, Throwable error) {
                CONSOLE.out().println("failed");
            }

            @Override
            public void onStopped() {
                CONSOLE.out().println("stopped");
            }
        };
        var loop = loop(monitor);
        Console.runWith(captured, loop::start);
        Console.runWith(receiving, () -> assertThat(loop.waitForStopped(5, TimeUnit.SECONDS), is(true)));
        assertThat(captured.output(), is("started" + System.lineSeparator() + "failed" + System.lineSeparator()
                + "stopped" + System.lineSeparator()));
        assertThat(receiving.output(), is(""));
    }

    @Test
    void testCallbacksKeepLoggerAndAnsiState() throws Exception {
        var ansi = AnsiState.create(true);
        var workerAnsi = new AtomicReference<AnsiState>();
        var diagnostics = LoggerRecorder.create(
                Logger.create(PrintStreams.DEVNULL, PrintStreams.DEVNULL, Level.DEBUG), Logger.Formatter.plain(), Level.DEBUG);
        var monitor = new TestMonitor(0) {
            @Override
            public void onStarted() {
                workerAnsi.set(AnsiState.current());
                LOGGER.info("started");
            }

            @Override
            public void onLoopFail(int cycle, Throwable error) {
                LOGGER.warn("failed");
            }

            @Override
            public void onStopped() {
                LOGGER.info("stopped");
            }
        };
        var loop = loop(monitor);
        Ambient.runWith(Ambient.of(diagnostics, ansi), loop::start);
        assertThat(loop.waitForStopped(5, TimeUnit.SECONDS), is(true));
        assertThat(workerAnsi.get(), sameInstance(ansi));
        assertThat(diagnostics.output(), is("started" + System.lineSeparator() + "WARNING: failed" + System.lineSeparator()
                + "stopped" + System.lineSeparator()));
    }

    private BuildLoop loop(BuildMonitor monitor) {
        var executor = new BuildExecutor(directory, monitor) {
            @Override
            public boolean willFork() {
                return false;
            }

            @Override
            public void execute(String... args) {
            }
        };
        var supplier = new ProjectSupplier() {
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
}
