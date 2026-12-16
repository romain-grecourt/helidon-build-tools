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

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;

import static java.util.Objects.requireNonNullElseGet;

/**
 * Executes a process with console I/O and bounded draining of output available at direct-child exit.
 */
public final class ProcessMonitor {
    private static final String EOL = System.lineSeparator();
    private final ProcessBuilder builder;
    private final String description;
    private final Runnable beforeShutdown;
    private final Runnable afterShutdown;
    private final CompletableFuture<Void> exitFuture = new CompletableFuture<>();
    private final AtomicBoolean shutdown = new AtomicBoolean();
    private final AtomicBoolean stopping = new AtomicBoolean();
    private Console console;
    private Logger logger;
    private volatile Process process;
    private Closeable outputResource;
    private Pipe output;
    private Pipe error;
    private boolean exited;

    private ProcessMonitor(Builder builder) {
        this.builder = builder.processBuilder;
        description = builder.description;
        console = builder.console;
        beforeShutdown = builder.beforeShutdown;
        afterShutdown = builder.afterShutdown;
        outputResource = builder.outputResource;
    }

    /**
     * Create a builder.
     *
     * @return builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Get the executed command.
     *
     * @return command
     */
    public List<String> command() {
        return List.copyOf(builder.command());
    }

    /**
     * Get the process console.
     *
     * @return console
     */
    public Console console() {
        return console;
    }

    /**
     * Start the process.
     *
     * @return this monitor
     * @throws IOException if process creation fails
     */
    public synchronized ProcessMonitor start() throws IOException {
        if (process != null) {
            throw new IllegalStateException("already started");
        }
        try {
            console = console.detach();
            logger = Logger.current();
        } catch (RuntimeException e) {
            closeOutputResource(e);
            throw e;
        }
        try (Console.Binding ignored = Console.bind(console);
             Logger.Binding logging = Logger.bind(logger)) {
            try {
                if (description != null) {
                    console.out().renderLine(description);
                }
                Logger.global().debug("Executing command: %s", String.join(" ", builder.command()));
                if (builder.redirectInput() == ProcessBuilder.Redirect.PIPE) {
                    File nullDevice = new File(File.separatorChar == '\\' ? "NUL" : "/dev/null");
                    builder.redirectInput(ProcessBuilder.Redirect.from(nullDevice));
                }
                builder.redirectOutput(ProcessBuilder.Redirect.PIPE);
                builder.redirectError(ProcessBuilder.Redirect.PIPE);
                process = builder.start();
                output = new Pipe(process.getInputStream(), console.out().outputStream(), stopping);
                error = new Pipe(process.getErrorStream(), console.err().outputStream(), stopping);
                Logger.global().debug("Process ID: %d", process.pid());
                MonitorThread.INSTANCE.register(this);
            } catch (IOException | RuntimeException e) {
                if (process != null) {
                    process.toHandle().destroyForcibly();
                }
                Pipe.abort(output, e);
                Pipe.abort(error, e);
                closeOutputResource(e);
                throw e;
            }
            return this;
        }
    }

    private void closeOutputResource() throws IOException {
        Closeable resource = outputResource;
        outputResource = null;
        if (resource != null) {
            resource.close();
        }
    }

    private void closeOutputResource(Throwable failure) {
        try {
            closeOutputResource();
        } catch (IOException | RuntimeException e) {
            if (e != failure) {
                failure.addSuppressed(e);
            }
        }
    }

    /**
     * Execute and wait for completion.
     *
     * @param timeout maximum wait
     * @param unit    timeout unit
     * @return this monitor
     * @throws IOException          if process creation fails
     * @throws ProcessException     if the timeout expires or child fails
     * @throws InterruptedException if interrupted
     */
    public ProcessMonitor execute(long timeout, TimeUnit unit) throws IOException, ProcessException, InterruptedException {
        return start().waitForCompletion(timeout, unit);
    }

    /**
     * Wait for direct-child exit and draining of the bytes available when its exit is observed.
     * Descendants retaining pipe handles do not delay completion; their later output is not consumed.
     *
     * @param timeout maximum wait
     * @param unit    timeout unit
     * @return this monitor
     * @throws ProcessException     if the timeout expires or child fails
     * @throws InterruptedException if interrupted
     */
    public ProcessMonitor waitForCompletion(long timeout, TimeUnit unit) throws ProcessException, InterruptedException {
        if (process == null) {
            throw new IllegalStateException("not started");
        }
        try {
            exitFuture.get(timeout, unit);
        } catch (TimeoutException e) {
            throw new ProcessTimeoutException();
        } catch (ExecutionException e) {
            throw new IllegalStateException("Process I/O failed", e.getCause());
        }
        if (process.exitValue() != 0 && !shutdown.get()) {
            throw new ProcessFailedException();
        }
        return this;
    }

    /**
     * Stop the process and finish draining its output.
     *
     * @return this monitor
     */
    public ProcessMonitor stop() {
        if (process == null) {
            throw new IllegalStateException("not started");
        }
        stopping.set(true);
        process.toHandle().destroy();
        try {
            try {
                exitFuture.get(3, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                process.toHandle().destroyForcibly();
                exitFuture.get(2, TimeUnit.SECONDS);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted stopping process " + process.pid(), e);
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Failed to stop process " + process.pid(), e);
        }
        return this;
    }

    /**
     * Test whether the process is alive.
     *
     * @return whether alive
     */
    public boolean isAlive() {
        Process child = process;
        return child != null && child.isAlive();
    }

    /**
     * Get combined captured console output.
     *
     * @return output snapshot
     */
    public String output() {
        return console.recorder().output();
    }

    /**
     * Get captured standard output.
     *
     * @return output snapshot
     */
    public String stdOut() {
        return console.recorder().stdOut();
    }

    /**
     * Get captured standard error.
     *
     * @return error snapshot
     */
    public String stdErr() {
        return console.recorder().stdErr();
    }

    /**
     * Process monitor builder.
     */
    public static final class Builder {
        private ProcessBuilder processBuilder;
        private String description;
        private Console console = Console.global();
        private Runnable beforeShutdown;
        private Runnable afterShutdown;
        private Closeable outputResource;

        private Builder() {
        }

        /**
         * Set the process builder.
         *
         * @param value process builder
         * @return this builder
         */
        public Builder processBuilder(ProcessBuilder value) {
            processBuilder = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Set the process description.
         *
         * @param value description
         * @return this builder
         */
        public Builder description(String value) {
            description = value;
            return this;
        }

        /**
         * Set the console owning process I/O and diagnostics.
         *
         * @param value console
         * @return this builder
         */
        public Builder console(Console value) {
            console = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Set the shutdown callback before child termination.
         *
         * @param value callback
         * @return this builder
         */
        public Builder beforeShutdown(Runnable value) {
            beforeShutdown = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Set the shutdown callback after complete draining.
         *
         * @param value callback
         * @return this builder
         */
        public Builder afterShutdown(Runnable value) {
            afterShutdown = Objects.requireNonNull(value);
            return this;
        }

        /**
         * Close an owned output adapter after the child output is drained, or on launch or I/O failure.
         *
         * @param resource owned output adapter
         * @return this builder
         */
        public Builder closeAfterOutput(Closeable resource) {
            outputResource = Objects.requireNonNull(resource);
            return this;
        }

        /**
         * Build a process monitor.
         *
         * @return monitor
         */
        public ProcessMonitor build() {
            Objects.requireNonNull(processBuilder, "processBuilder required");
            return new ProcessMonitor(this);
        }
    }

    private static final class Pipe {
        private final InputStream input;
        private final OutputStream output;
        private final AtomicBoolean stopping;
        private byte[] buffer;
        private int remaining = -1;

        Pipe(InputStream input, OutputStream output, AtomicBoolean stopping) {
            this.input = input;
            this.output = output;
            this.stopping = stopping;
        }

        int available() throws IOException {
            try {
                return input.available();
            } catch (IOException e) {
                if (stopping.get()) {
                    return 0;
                }
                throw e;
            }
        }

        void freeze() throws IOException {
            remaining = available();
        }

        boolean tick(Console console, Logger logger) throws IOException {
            if (remaining == 0) {
                return false;
            }
            int available = available();
            if (remaining >= 0) {
                available = Math.min(remaining, available);
                if (available == 0) {
                    remaining = 0;
                }
            }
            if (available == 0) {
                return false;
            }
            if (buffer == null) {
                buffer = new byte[8192];
            }
            int count;
            try {
                count = input.read(buffer, 0, Math.min(buffer.length, available));
            } catch (IOException e) {
                if (!stopping.get()) {
                    throw e;
                }
                count = -1;
            }
            if (count > 0) {
                if (remaining >= 0) {
                    remaining -= count;
                }
                try (Console.Binding ignored = Console.bind(console);
                     Logger.Binding logging = Logger.bind(logger)) {
                    output.write(buffer, 0, count);
                    output.flush();
                }
                return true;
            }
            if (remaining >= 0) {
                remaining = 0;
            }
            return false;
        }

        void finish() throws IOException {
            try {
                output.close();
            } finally {
                input.close();
            }
        }

        static void abort(Pipe pipe, Throwable failure) {
            if (pipe == null) {
                return;
            }
            try {
                pipe.finish();
            } catch (Throwable e) {
                if (e != failure) {
                    failure.addSuppressed(e);
                }
            }
        }
    }

    private static final class MonitorThread extends Thread {
        private static final MonitorThread INSTANCE = new MonitorThread();
        private volatile ProcessMonitor[] processes = new ProcessMonitor[0];

        MonitorThread() {
            super("process-output-monitor");
            setDaemon(true);
            Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "process-shutdown"));
            start();
        }

        @Override
        public void run() {
            int delay = 0;
            //noinspection InfiniteLoopStatement
            while (true) {
                ProcessMonitor[] current = processes;
                if (current.length == 0) {
                    delay = 0;
                    LockSupport.park(this);
                    continue;
                }
                boolean work = false;
                for (ProcessMonitor monitor : current) {
                    work |= tick(monitor);
                }
                if (work) {
                    delay = 0;
                } else {
                    delay = Math.min(delay + 50, 250);
                    LockSupport.parkNanos(this, TimeUnit.MILLISECONDS.toNanos(delay));
                }
            }
        }

        synchronized void register(ProcessMonitor monitor) {
            monitor.process.onExit().thenRun(() -> LockSupport.unpark(this));
            ProcessMonitor[] next = Arrays.copyOf(processes, processes.length + 1);
            next[processes.length] = monitor;
            processes = next;
            LockSupport.unpark(this);
        }

        synchronized void remove(ProcessMonitor monitor) {
            ProcessMonitor[] current = processes;
            for (int i = 0; i < current.length; i++) {
                if (current[i] == monitor) {
                    ProcessMonitor[] next = new ProcessMonitor[current.length - 1];
                    System.arraycopy(current, 0, next, 0, i);
                    System.arraycopy(current, i + 1, next, i, next.length - i);
                    processes = next;
                    return;
                }
            }
        }

        boolean tick(ProcessMonitor monitor) {
            try {
                if (!monitor.exited && !monitor.isAlive()) {
                    monitor.output.freeze();
                    monitor.error.freeze();
                    monitor.exited = true;
                }
                boolean work = monitor.output.tick(monitor.console, monitor.logger);
                work |= monitor.error.tick(monitor.console, monitor.logger);
                if (monitor.exited && monitor.output.remaining == 0 && monitor.error.remaining == 0) {
                    try (Console.Binding ignored = Console.bind(monitor.console);
                         Logger.Binding logging = Logger.bind(monitor.logger)) {
                        try {
                            monitor.output.finish();
                        } finally {
                            monitor.error.finish();
                        }
                        monitor.closeOutputResource();
                    }
                    remove(monitor);
                    monitor.exitFuture.complete(null);
                    return true;
                }
                return work;
            } catch (Throwable e) {
                try (Console.Binding ignored = Console.bind(monitor.console);
                     Logger.Binding logging = Logger.bind(monitor.logger)) {
                    monitor.process.toHandle().destroyForcibly();
                    Pipe.abort(monitor.output, e);
                    Pipe.abort(monitor.error, e);
                    monitor.closeOutputResource(e);
                    remove(monitor);
                    monitor.exitFuture.completeExceptionally(e);
                    return true;
                }
            }
        }

        void shutdown() {
            for (ProcessMonitor monitor : processes) {
                try (Console.Binding ignored = Console.bind(monitor.console);
                     Logger.Binding logging = Logger.bind(monitor.logger)) {
                    monitor.shutdown.set(true);
                    try {
                        if (monitor.beforeShutdown != null) {
                            monitor.beforeShutdown.run();
                        }
                    } finally {
                        monitor.stop();
                    }
                    if (monitor.afterShutdown != null) {
                        monitor.afterShutdown.run();
                    }
                } catch (RuntimeException e) {
                    monitor.exitFuture.completeExceptionally(e);
                }
            }
        }
    }

    /**
     * Process exception.
     */
    public abstract class ProcessException extends Exception {

        private final String reason;

        private ProcessException(String reason) {
            this.reason = reason;
        }

        @Override
        public String getMessage() {
            final StringBuilder message = new StringBuilder()
                    .append(requireNonNullElseGet(description, () -> String.join(" ", builder.command())))
                    .append(" ")
                    .append(reason);
            if (!output().isEmpty()) {
                message.append(EOL);
                for (String line : output().split("\\R")) {
                    message.append("    ").append(line).append(EOL);
                }
            }
            return message.toString();
        }

        /**
         * Returns the process monitor.
         *
         * @return The monitor.
         */
        public ProcessMonitor monitor() {
            return ProcessMonitor.this;
        }
    }

    /**
     * Process timeout exception.
     */
    public final class ProcessTimeoutException extends ProcessException {

        private ProcessTimeoutException() {
            super("timed out");
        }
    }

    /**
     * Process failed exception.
     */
    public final class ProcessFailedException extends ProcessException {

        private ProcessFailedException() {
            super(" failed with exit code " + process.exitValue());
        }
    }
}
