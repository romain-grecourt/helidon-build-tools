/*
 * Copyright (c) 2025, 2026 Oracle and/or its affiliates.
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
package io.helidon.build.cli.tests;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.ProcessMonitor.ProcessException;
import io.helidon.build.common.Unchecked.CheckedSupplier;
import io.helidon.build.common.ansi.AnsiEscapes;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

abstract class ProcessInvocation {

    private static final Logger LOGGER = Logger.global();

    static {
        LOGGER.level(Level.DEBUG);
    }

    protected Path cwd;
    protected Path logDir;
    protected List<String> args = List.of();

    ProcessInvocation args(String... args) {
        this.args = Arrays.asList(args);
        return this;
    }

    ProcessInvocation cwd(Path cwd) {
        this.cwd = cwd;
        return this;
    }

    ProcessInvocation logDir(Path logDir) {
        this.logDir = logDir;
        return this;
    }

    abstract Monitor start();

    Monitor start(Path logFile, CheckedSupplier<ProcessMonitor, Exception> launch) {
        try {
            var log = Files.newOutputStream(logFile);
            var recorder = ConsoleRecorder.create(Console.builder().output(log).error(log).build());
            try {
                return new Monitor(Console.callWith(recorder, launch), recorder, cwd, log);
            } catch (IOException | IllegalStateException | Error e) {
                try (log) {
                    throw e;
                }
            } catch (Exception e) {
                try (log) {
                    throw new MonitorException(recorder.output(), e);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static class MonitorException extends RuntimeException {
        private final String output;

        MonitorException(String output, Exception cause) {
            super(cause);
            this.output = AnsiEscapes.strip(output);
        }

        String output() {
            return output;
        }
    }

    static class Monitor implements AutoCloseable {
        final ProcessMonitor monitor;
        final ConsoleRecorder recorder;
        final Path cwd;
        private final OutputStream log;

        Monitor(ProcessMonitor monitor, ConsoleRecorder recorder, Path cwd, OutputStream log) {
            this.monitor = monitor;
            this.recorder = recorder;
            this.cwd = cwd;
            this.log = log;
        }

        String output() {
            return AnsiEscapes.strip(rawOutput());
        }

        String rawOutput() {
            return recorder.output();
        }

        Path cwd() {
            return cwd;
        }

        @Override
        public void close() {
            try (log) {
                monitor.stop();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        boolean isAlive() {
            return monitor.isAlive();
        }

        void await() throws MonitorException {
            try {
                monitor.waitForCompletion(10, TimeUnit.MINUTES);
            } catch (ProcessException | InterruptedException e) {
                throw new MonitorException(rawOutput(), e);
            }
        }

        void await(WaitStrategy strategy) {
            strategy.await(this);
        }
    }
}
