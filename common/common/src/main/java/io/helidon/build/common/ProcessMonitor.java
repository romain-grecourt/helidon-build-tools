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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;

import io.helidon.build.common.console.Console;

import static java.util.Objects.requireNonNullElseGet;

/**
 * Executes a process with coordinated console I/O and complete output draining.
 */
public final class ProcessMonitor {
    private static final String EOL = System.lineSeparator();
    private static final MonitorThread MONITOR_THREAD = new MonitorThread();
    private final ProcessBuilder builder;
    private final String description;
    private final Runnable beforeShutdown;
    private final Runnable afterShutdown;
    private final CompletableFuture<Void> exitFuture = new CompletableFuture<>();
    private final AtomicBoolean shutdown = new AtomicBoolean();
    private final AtomicBoolean stopping = new AtomicBoolean();
    private Console console;
    private volatile Process process;
    private volatile IOException inputFailure;
    private volatile boolean inputReleased;
    private volatile InputStream input;
    private Pipe output;
    private Pipe error;

    private ProcessMonitor(Builder builder) {
        this.builder = builder.processBuilder;
        description = builder.description;
        console = builder.console;
        beforeShutdown = builder.beforeShutdown;
        afterShutdown = builder.afterShutdown;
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
        console = console.detach();
        try (Console.Binding ignored = Console.bind(console)) {
            if (description != null) {
                console.out().println(description);
            }
            console.logger().debug("Executing command: %s", String.join(" ", builder.command()));
            input = console.in().openStream();
            try {
                builder.redirectInput(ProcessBuilder.Redirect.PIPE);
                builder.redirectOutput(ProcessBuilder.Redirect.PIPE);
                builder.redirectError(ProcessBuilder.Redirect.PIPE);
                process = builder.start();
                output = new Pipe(process.getInputStream(), console.out().openStream(), stopping);
                error = new Pipe(process.getErrorStream(), console.err().openStream(), stopping);
            } catch (IOException | RuntimeException e) {
                releaseInput();
                if (process != null) {
                    process.toHandle().destroyForcibly();
                }
                MonitorThread.abort(output, e);
                MonitorThread.abort(error, e);
                throw e;
            }
            Thread forwarding = new Thread(() -> {
                try (Console.Binding ignored2 = Console.bind(console)) {
                    forwardInput();
                }
            }, "process-input-" + process.pid());
            forwarding.setDaemon(true);
            forwarding.start();
            console.logger().debug("Process ID: %d", process.pid());
            MONITOR_THREAD.register(this);
            return this;
        }
    }

    private void forwardInput() {
        try (OutputStream destination = process.getOutputStream()) {
            byte[] bytes = new byte[8192];
            while (!inputReleased) {
                int count;
                try {
                    count = input.read(bytes);
                } catch (IOException e) {
                    if (!inputReleased && process.isAlive()) {
                        inputFailure = e;
                        stopping.set(true);
                        process.toHandle().destroy();
                    }
                    break;
                }
                if (count < 0 || inputReleased) {
                    break;
                }
                try {
                    destination.write(bytes, 0, count);
                    destination.flush();
                } catch (IOException e) {
                    // the child may stop accepting input before it exits
                    break;
                }
            }
        } catch (IOException ignored) {
            // child exit may already have closed its stdin pipe
        } finally {
            releaseInput();
        }
    }

    private synchronized void releaseInput() {
        inputReleased = true;
        if (input != null) {
            try {
                input.close();
            } catch (IOException e) {
                inputFailure = e;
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
     * Wait for exit and complete draining, including when the process has already exited.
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
     * Stop the process and release input without waiting on its borrowed source.
     *
     * @return this monitor
     */
    public ProcessMonitor stop() {
        if (process == null) {
            throw new IllegalStateException("not started");
        }
        stopping.set(true);
        releaseInput();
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
        private Runnable beforeShutdown = () -> {
        };
        private Runnable afterShutdown = () -> {
        };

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
        private final byte[] buffer = new byte[8192];
        private final AtomicBoolean stopping;

        private Pipe(InputStream input, OutputStream output, AtomicBoolean stopping) {
            this.input = input;
            this.output = output;
            this.stopping = stopping;
        }

        private boolean tick() throws IOException {
            int available;
            try {
                available = input.available();
            } catch (IOException e) {
                if (stopping.get()) {
                    return false;
                }
                throw e;
            }
            if (available == 0) {
                return false;
            }
            int count = read(Math.min(buffer.length, available));
            if (count > 0) {
                output.write(buffer, 0, count);
                output.flush();
            }
            return count > 0;
        }

        private int read(int length) throws IOException {
            try {
                return input.read(buffer, 0, length);
            } catch (IOException e) {
                if (stopping.get()) {
                    return -1;
                }
                throw e;
            }
        }

        private void drain() throws IOException {
            try (InputStream ignored = input; OutputStream destination = output) {
                int count;
                while ((count = read(buffer.length)) >= 0) {
                    destination.write(buffer, 0, count);
                }
            }
        }
    }

    private static final class MonitorThread extends Thread {
        private final List<ProcessMonitor> processes = new CopyOnWriteArrayList<>();

        private MonitorThread() {
            super("process-output-monitor");
            setDaemon(true);
            start();
            Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "process-shutdown"));
        }

        private void register(ProcessMonitor monitor) {
            processes.add(monitor);
            LockSupport.unpark(this);
        }

        @Override
        public void run() {
            while (true) {
                boolean work = false;
                for (ProcessMonitor monitor : processes) {
                    work |= tick(monitor);
                }
                if (!work) {
                    LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(10));
                }
            }
        }

        private boolean tick(ProcessMonitor monitor) {
            try (Console.Binding ignored = Console.bind(monitor.console)) {
                boolean work = monitor.output.tick();
                work |= monitor.error.tick();
                if (!monitor.isAlive()) {
                    monitor.releaseInput();
                    try {
                        monitor.output.drain();
                    } finally {
                        monitor.error.drain();
                    }
                    if (monitor.inputFailure != null) {
                        throw monitor.inputFailure;
                    }
                    processes.remove(monitor);
                    monitor.exitFuture.complete(null);
                }
                return work;
            } catch (Throwable e) {
                try (Console.Binding ignored = Console.bind(monitor.console)) {
                    monitor.releaseInput();
                    monitor.process.toHandle().destroyForcibly();
                    abort(monitor.output, e);
                    abort(monitor.error, e);
                    processes.remove(monitor);
                    monitor.exitFuture.completeExceptionally(e);
                    return true;
                }
            }
        }

        private static void abort(Pipe pipe, Throwable failure) {
            if (pipe == null) {
                return;
            }
            try {
                pipe.input.close();
            } catch (Throwable e) {
                if (e != failure) {
                    failure.addSuppressed(e);
                }
            }
            try {
                pipe.output.close();
            } catch (Throwable e) {
                if (e != failure) {
                    failure.addSuppressed(e);
                }
            }
        }

        private void shutdown() {
            for (ProcessMonitor monitor : processes) {
                try (Console.Binding ignored = Console.bind(monitor.console)) {
                    monitor.shutdown.set(true);
                    try {
                        monitor.beforeShutdown.run();
                    } finally {
                        monitor.stop();
                    }
                    monitor.afterShutdown.run();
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
