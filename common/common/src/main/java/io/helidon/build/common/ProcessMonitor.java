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
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;

import io.helidon.build.common.ProcessInvocation.Monitor;
import io.helidon.build.common.ProcessInvocation.ProcessException;
import io.helidon.build.common.ProcessInvocation.ProcessFailedException;
import io.helidon.build.common.ProcessInvocation.ProcessTimeoutException;
import io.helidon.build.common.ansi.AnsiEscapes;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;

import static io.helidon.build.common.ProcessInvocation.requireTimeoutNanos;
import static java.util.Objects.requireNonNull;

/**
 * Executes a process with console I/O and bounded draining of output available at direct-child exit.
 */
final class ProcessMonitor implements Monitor {
    private static final Logger LOGGER = Logger.global();
    private static final Duration READINESS_TIMEOUT = Duration.ofMinutes(5);
    private static final long POLL_NANOS = Duration.ofSeconds(1).toNanos();

    private final ProcessBuilder processBuilder;
    private final String description;
    private final Runnable beforeShutdown;
    private final Runnable afterShutdown;
    private final Console console;
    private final boolean captureOutput;
    private final Long timeoutNanos;
    private final CompletableFuture<Void> exitFuture = new CompletableFuture<>();
    private final AtomicBoolean shutdown = new AtomicBoolean();
    private final AtomicBoolean stopping = new AtomicBoolean();
    private Ambient ambient;
    private ConsoleRecorder recorder;
    private volatile Process process;
    private Closeable outputResource;
    private Pipe output;
    private Pipe error;
    private boolean exited;

    ProcessMonitor(ProcessBuilder processBuilder,
                   String description,
                   Console console,
                   boolean captureOutput,
                   Runnable beforeShutdown,
                   Runnable afterShutdown,
                   Closeable outputResource,
                   Long timeoutNanos) {
        this.processBuilder = processBuilder;
        this.description = description;
        this.console = console;
        this.captureOutput = captureOutput;
        this.beforeShutdown = beforeShutdown;
        this.afterShutdown = afterShutdown;
        this.outputResource = outputResource;
        this.timeoutNanos = timeoutNanos;
    }

    void start(OutputStream stdout, OutputStream stderr) throws IOException {
        try {
            ambient = Ambient.of(console, Logger.current(), AnsiState.current());
        } catch (RuntimeException | Error e) {
            closeOutputResource(e);
            throw e;
        }
        Ambient.runWith(ambient, () -> startProcess(stdout, stderr));
    }

    @Override
    public void close() {
        if (exitFuture.isDone()) {
            return;
        }
        requestStop();
        try {
            awaitStop(exitFuture, () -> process.toHandle().destroyForcibly());
        } catch (ExecutionException | TimeoutException e) {
            throw new IllegalStateException("Failed to stop process " + process.pid(), e);
        }
    }

    @Override
    public Path directory() {
        File directory = processBuilder.directory();
        return directory == null ? Path.of("").toAbsolutePath() : directory.toPath();
    }

    @Override
    public boolean isAlive() {
        return process.isAlive();
    }

    @Override
    public String stdOut() {
        return recorder().stdOut();
    }

    @Override
    public String stdErr() {
        return recorder().stdErr();
    }

    @Override
    public String output() {
        return recorder().output();
    }

    @Override
    public String plainOutput() {
        return AnsiEscapes.strip(output());
    }

    @Override
    public Monitor await() throws ProcessException, InterruptedException {
        return awaitSuccess(timeoutNanos);
    }

    @Override
    public Monitor await(Duration timeout) throws ProcessException, InterruptedException {
        return awaitSuccess(requireTimeoutNanos(timeout));
    }

    @Override
    public Monitor await(WaitStrategy strategy) throws ProcessException, InterruptedException {
        return await(strategy, READINESS_TIMEOUT);
    }

    @Override
    public Monitor await(WaitStrategy strategy, Duration timeout) throws ProcessException, InterruptedException {
        requireNonNull(strategy);
        long deadline = System.nanoTime() + requireTimeoutNanos(timeout);
        while (true) {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            boolean drained = exitFuture.isDone();
            long remaining = Math.max(0, deadline - System.nanoTime());
            if (strategy.ready(this, Duration.ofNanos(Math.min(POLL_NANOS, remaining)))) {
                return this;
            }
            if (drained) {
                requireSuccess(awaitExit());
                throw new ProcessException(this, "exited before " + strategy.description());
            }
            remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new ProcessTimeoutException(this, "timed out waiting for " + strategy.description());
            }
            try {
                exitCode(Math.min(POLL_NANOS, remaining));
            } catch (TimeoutException e) {
                // poll again before the deadline
            }
        }
    }

    @Override
    public int awaitExit() throws InterruptedException {
        try {
            return exitCode(null);
        } catch (TimeoutException e) {
            throw new AssertionError(e);
        }
    }

    @Override
    public int awaitExit(Duration timeout) throws ProcessTimeoutException, InterruptedException {
        return awaitExit(requireTimeoutNanos(timeout));
    }

    String failureMessage(String reason) {
        return (description == null ? String.join(" ", processBuilder.command()) : description) + " " + reason;
    }

    private static void awaitStop(CompletableFuture<Void> drained, Runnable forceStop)
            throws ExecutionException, TimeoutException {
        try {
            awaitStop(drained, 3);
        } catch (TimeoutException e) {
            forceStop.run();
            awaitStop(drained, 2);
        }
    }

    private static void awaitStop(CompletableFuture<Void> drained, int seconds) throws ExecutionException, TimeoutException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        boolean interrupted = false;
        try {
            while (true) {
                try {
                    drained.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS);
                    return;
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private void startProcess(OutputStream stdout, OutputStream stderr) throws IOException {
        try {
            Console processConsole = Console.current();
            if (description != null) {
                processConsole.out().renderLine(description);
            }
            LOGGER.debug("Executing command: %s", String.join(" ", processBuilder.command()));
            Console destination = Console.create(processConsole, stdout, stderr);
            if (captureOutput) {
                recorder = ConsoleRecorder.create(destination);
                destination = recorder;
            }
            process = processBuilder.start();
            output = new Pipe(process.getInputStream(), destination.out().outputStream(), stopping);
            OutputStream errorSink = processBuilder.redirectErrorStream() ? OutputStream.nullOutputStream()
                    : destination.err().outputStream();
            error = new Pipe(process.getErrorStream(), errorSink, stopping);
            LOGGER.debug("Process ID: %d", process.pid());
            MonitorThread.INSTANCE.register(this);
        } catch (IOException | RuntimeException | Error e) {
            if (process != null) {
                process.toHandle().destroyForcibly();
            }
            Pipe.abort(output, e);
            Pipe.abort(error, e);
            closeOutputResource(e);
            throw e;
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
        } catch (IOException | RuntimeException | Error e) {
            if (e != failure) {
                failure.addSuppressed(e);
            }
        }
    }

    private int exitCode(Long timeoutNanos) throws InterruptedException, TimeoutException {
        try {
            if (timeoutNanos == null) {
                exitFuture.get();
            } else {
                exitFuture.get(timeoutNanos, TimeUnit.NANOSECONDS);
            }
        } catch (ExecutionException e) {
            throw new IllegalStateException("Process I/O failed", e.getCause());
        }
        return process.exitValue();
    }

    private void requestStop() {
        if (!exitFuture.isDone()) {
            stopping.set(true);
            process.toHandle().destroy();
        }
    }

    private int awaitExit(long timeoutNanos) throws ProcessTimeoutException, InterruptedException {
        try {
            return exitCode(timeoutNanos);
        } catch (TimeoutException e) {
            throw new ProcessTimeoutException(this, "timed out");
        }
    }

    private Monitor awaitSuccess(Long timeoutNanos) throws ProcessFailedException, ProcessTimeoutException, InterruptedException {
        requireSuccess(timeoutNanos == null ? awaitExit() : awaitExit(timeoutNanos));
        return this;
    }

    private void requireSuccess(int exitCode) throws ProcessFailedException {
        if (exitCode != 0 && !shutdown.get()) {
            throw new ProcessFailedException(this, exitCode);
        }
    }

    private ConsoleRecorder recorder() {
        if (recorder == null) {
            throw new IllegalStateException("Process output capture is disabled");
        }
        return recorder;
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

        boolean tick() throws IOException {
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
                output.write(buffer, 0, count);
                output.flush();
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
    }

    private static final class MonitorThread extends Thread {
        private static final MonitorThread INSTANCE = new MonitorThread();
        private final ReentrantLock lock = new ReentrantLock();
        private volatile ProcessMonitor[] processes = new ProcessMonitor[0];

        MonitorThread() {
            super("process-output-monitor");
            setDaemon(true);
            Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "process-shutdown"));
            start();
        }

        static void forceStopRemaining(ProcessMonitor[] monitors) {
            for (ProcessMonitor monitor : monitors) {
                try {
                    if (monitor.isAlive()) {
                        monitor.process.toHandle().destroyForcibly();
                    }
                } catch (RuntimeException ignored) {
                    // continue stopping the other children
                }
            }
        }

        static TickResult drainOutput(ProcessMonitor monitor) throws IOException {
            if (!monitor.exited && !monitor.isAlive()) {
                monitor.output.freeze();
                monitor.error.freeze();
                monitor.exited = true;
            }
            boolean work = monitor.output.tick();
            work |= monitor.error.tick();
            if (!monitor.exited || monitor.output.remaining != 0 || monitor.error.remaining != 0) {
                return work ? TickResult.WORKED : TickResult.IDLE;
            }
            try {
                monitor.output.finish();
            } finally {
                monitor.error.finish();
            }
            monitor.closeOutputResource();
            return TickResult.DRAINED;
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

        void register(ProcessMonitor monitor) {
            monitor.process.onExit().thenRun(() -> LockSupport.unpark(this));
            lock.lock();
            try {
                ProcessMonitor[] next = Arrays.copyOf(processes, processes.length + 1);
                next[processes.length] = monitor;
                processes = next;
            } finally {
                lock.unlock();
            }
            LockSupport.unpark(this);
        }

        void remove(ProcessMonitor monitor) {
            lock.lock();
            try {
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
            } finally {
                lock.unlock();
            }
        }

        boolean tick(ProcessMonitor monitor) {
            TickResult result;
            try {
                result = Ambient.callWith(monitor.ambient, () -> drainOutput(monitor));
            } catch (Throwable e) {
                Ambient.runWith(monitor.ambient, () -> {
                    monitor.process.toHandle().destroyForcibly();
                    Pipe.abort(monitor.output, e);
                    Pipe.abort(monitor.error, e);
                    monitor.closeOutputResource(e);
                    remove(monitor);
                    monitor.exitFuture.completeExceptionally(e);
                });
                return true;
            }
            if (result == TickResult.DRAINED) {
                remove(monitor);
                monitor.exitFuture.complete(null);
            }
            return result != TickResult.IDLE;
        }

        void shutdown() {
            ProcessMonitor[] active = processes;
            List<ProcessMonitor> callbacks = new ArrayList<>();
            for (ProcessMonitor monitor : active) {
                monitor.shutdown.set(true);
                try {
                    Ambient.runWith(monitor.ambient, () -> {
                        try {
                            if (monitor.beforeShutdown != null) {
                                monitor.beforeShutdown.run();
                            }
                        } finally {
                            monitor.requestStop();
                        }
                    });
                    if (monitor.afterShutdown != null) {
                        callbacks.add(monitor);
                    }
                } catch (RuntimeException ignored) {
                    // continue shutting down the other children
                }
            }

            CompletableFuture<Void> drained = CompletableFuture.allOf(
                Arrays.stream(active)
                    .map(monitor -> monitor.exitFuture)
                    .toArray(CompletableFuture<?>[]::new));
            try {
                awaitStop(drained, () -> forceStopRemaining(active));
            } catch (ExecutionException | TimeoutException ignored) {
                // run callbacks for children that finished draining
            }

            for (ProcessMonitor monitor : callbacks) {
                if (monitor.exitFuture.isDone() && !monitor.exitFuture.isCompletedExceptionally()) {
                    try {
                        Ambient.runWith(monitor.ambient, monitor.afterShutdown::run);
                    } catch (RuntimeException ignored) {
                        // continue with the other callbacks
                    }
                }
            }
        }

        enum TickResult {
            IDLE,
            WORKED,
            DRAINED
        }
    }
}
