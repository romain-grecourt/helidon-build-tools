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
package io.helidon.build.cli.impl;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.LazyValue;
import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.ProcessMonitor.ProcessException;
import io.helidon.build.common.ansi.AnsiEscapes;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import static io.helidon.build.common.FileUtils.ensureDirectory;
import static io.helidon.build.common.FileUtils.location;
import static io.helidon.build.common.FileUtils.requireJavaExecutable;
import static io.helidon.build.common.FileUtils.unique;

class ProcessInvocation {

    private static final Logger LOGGER = Logger.global();

    static final LazyValue<String> CLI_JAR = new LazyValue<>(ProcessInvocation::cliJar);
    static final LazyValue<String> JAVA_BIN = new LazyValue<>(() -> requireJavaExecutable().toString());

    protected Path cwd;
    protected String stdIn;
    private Path pathPrefix;
    protected List<String> args = List.of();
    private List<String> jvmArgs = List.of();

    ProcessInvocation args(String... args) {
        this.args = Arrays.asList(args);
        return this;
    }

    ProcessInvocation jvmArgs(String... args) {
        this.jvmArgs = List.of(args);
        return this;
    }

    ProcessInvocation cwd(Path cwd) {
        this.cwd = cwd;
        return this;
    }

    ProcessInvocation stdIn(String stdIn) {
        this.stdIn = stdIn;
        return this;
    }

    ProcessInvocation pathPrefix(Path pathPrefix) {
        this.pathPrefix = pathPrefix;
        return this;
    }

    Monitor start() {
        var cmd = new ArrayList<>(List.of(JAVA_BIN.get(), "-Xmx128M", "-Duser.home=" + cwd));
        cmd.addAll(jvmArgs);
        cmd.addAll(List.of("-jar", CLI_JAR.get()));
        cmd.addAll(args);
        ensureDirectory(cwd);
        var logFile = unique(cwd, "cli", ".log");
        try {
            var builder = new ProcessBuilder(cmd).directory(cwd.toFile());
            if (pathPrefix != null) {
                builder.environment().compute("PATH", (key, value) -> pathPrefix + File.pathSeparator + value);
            }
            if (stdIn != null) {
                builder.redirectInput(Files.writeString(cwd.resolve("stdin.txt"), stdIn).toFile());
            }
            LOGGER.debug("Executing: " + String.join(" ", cmd));
            var logger = Logger.create(Level.INFO);
            var logStream = Files.newOutputStream(logFile);
            var recorder = ConsoleRecorder.create(Console.builder()
                    .output(logStream)
                    .error(logStream)
                    .build());
            var processMonitor = ProcessMonitor.builder()
                    .processBuilder(builder)
                    .console(recorder)
                    .closeAfterOutput(logStream)
                    .build();
            try {
                return Logger.callWith(logger, () -> new Monitor(processMonitor.start(), recorder, cwd));
            } catch (RuntimeException ex) {
                throw new MonitorException(recorder.output(), ex);
            }
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }

    static String cliJar() {
        return location(ProcessInvocation.class).resolve("../helidon-cli.jar").normalize().toString();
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

        Monitor(ProcessMonitor monitor, ConsoleRecorder recorder, Path cwd) {
            this.monitor = monitor;
            this.recorder = recorder;
            this.cwd = cwd;
        }

        @SuppressWarnings("unused")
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
            monitor.stop();
        }

        void await() throws MonitorException {
            try {
                monitor.waitForCompletion(10, TimeUnit.MINUTES);
            } catch (ProcessException | InterruptedException e) {
                throw new MonitorException(rawOutput(), e);
            }
        }
    }
}
