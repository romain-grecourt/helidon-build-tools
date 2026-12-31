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
import java.io.OutputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Supplier;

import io.helidon.build.common.Unchecked.CheckedBiConsumer;
import io.helidon.build.common.console.Console;

import static java.util.Objects.requireNonNull;

/**
 * Shared launch options and lifecycle for process invocations.
 * Starting and waiting use checked exceptions to distinguish launch I/O failures, child failures,
 * timeouts, and interruption at the call site.
 *
 * @param <I> concrete invocation type
 */
public abstract class ProcessInvocation<I extends ProcessInvocation<I>> {
    private final List<String> args = new ArrayList<>();
    private final Map<String, String> environment = new LinkedHashMap<>();
    private final List<Path> pathPrefixes = new ArrayList<>();
    private Path directory;
    private boolean mergeError;
    private ProcessBuilder.Redirect input = ProcessBuilder.Redirect.from(
            new File(OSType.CURRENT_OS == OSType.Windows ? "NUL" : "/dev/null"));
    private Console console = Console.global();
    private Console.Output output;
    private Console.Output error;
    private Supplier<OutputStream> outputLines;
    private Supplier<OutputStream> errorLines;
    private Closeable outputResource;
    private boolean captureOutput;
    private String description;
    private Runnable beforeShutdown;
    private Runnable afterShutdown;
    private Long timeoutNanos;

    /**
     * Create an invocation with the shared launch defaults.
     */
    protected ProcessInvocation() {
    }

    /**
     * Prepend a directory to the child search path, preserving the variable's spelling on Windows.
     *
     * @param environment child environment
     * @param path        directory to prepend
     */
    protected static void prependPath(Map<String, String> environment, Path path) {
        requireNonNull(environment);
        requireNonNull(path);
        String key = OSType.CURRENT_OS == OSType.Windows
                ? environment.keySet().stream().filter("PATH"::equalsIgnoreCase).findFirst().orElse("PATH")
                : "PATH";
        environment.compute(key, (k, old) -> old == null || old.isEmpty() ? path.toString() : path + File.pathSeparator + old);
    }

    static long requireTimeoutNanos(Duration timeout) {
        requireNonNull(timeout);
        if (timeout.isNegative()) {
            throw new IllegalArgumentException("Negative process timeout");
        }
        return timeout.toNanos();
    }

    /**
     * Get the concrete invocation.
     *
     * @return this invocation
     */
    protected abstract I self();

    /**
     * Assemble the executable and its arguments. The supplied child environment already contains the
     * caller's changes and can be configured for the executable.
     *
     * @param environment child environment
     * @return prepared command
     */
    protected abstract List<String> prepare(Map<String, String> environment);

    /**
     * Get the caller's arguments.
     *
     * @return argument snapshot
     */
    protected final List<String> arguments() {
        return List.copyOf(args);
    }

    /**
     * Get the configured working directory.
     *
     * @return directory or {@code null} for the current working directory
     */
    protected final Path directory() {
        return directory;
    }

    /**
     * Add arguments to the command.
     *
     * @param values arguments
     * @return this invocation
     */
    public final I args(String... values) {
        return args(List.of(values));
    }

    /**
     * Add arguments to the command.
     *
     * @param values arguments
     * @return this invocation
     */
    public final I args(List<String> values) {
        args.addAll(List.copyOf(values));
        return self();
    }

    /**
     * Set the working directory.
     *
     * @param value working directory
     * @return this invocation
     */
    public final I directory(Path value) {
        directory = requireNonNull(value);
        return self();
    }

    /**
     * Set a child environment variable.
     *
     * @param name  variable name
     * @param value variable value
     * @return this invocation
     */
    public final I environment(String name, String value) {
        environment.put(requireNonNull(name), requireNonNull(value));
        return self();
    }

    /**
     * Add a directory at the front of the child search path.
     *
     * @param value directory
     * @return this invocation
     */
    public final I pathPrefix(Path value) {
        pathPrefixes.add(requireNonNull(value));
        return self();
    }

    /**
     * Read standard input from a file.
     *
     * @param file input file
     * @return this invocation
     */
    public final I input(Path file) {
        input = ProcessBuilder.Redirect.from(requireNonNull(file).toFile());
        return self();
    }

    /**
     * Inherit native standard input.
     *
     * @return this invocation
     */
    public final I inheritInput() {
        input = ProcessBuilder.Redirect.INHERIT;
        return self();
    }

    /**
     * Select the console for the launch, including its default output channels.
     *
     * @param value console
     * @return this invocation
     */
    public final I console(Console value) {
        console = requireNonNull(value);
        return self();
    }

    /**
     * Send standard output to a caller-owned destination.
     *
     * @param value destination
     * @return this invocation
     */
    public final I output(Console.Output value) {
        output = requireNonNull(value);
        outputLines = null;
        return self();
    }

    /**
     * Send standard error to a caller-owned destination.
     *
     * @param value destination
     * @return this invocation
     */
    public final I error(Console.Output value) {
        error = requireNonNull(value);
        errorLines = null;
        return self();
    }

    /**
     * Consume standard output as UTF-8 lines.
     *
     * @param callback callback for each line without its terminator
     * @return this invocation
     */
    public final I outputLines(Consumer<String> callback) {
        return outputLines(StandardCharsets.UTF_8, callback);
    }

    /**
     * Consume standard output as lines. The callback runs on the shared drainer and must return promptly.
     *
     * @param charset  child output charset
     * @param callback callback for each line without its terminator
     * @return this invocation
     */
    public final I outputLines(Charset charset, Consumer<String> callback) {
        requireNonNull(callback);
        return outputLines(charset, (line, terminator) -> callback.accept(line));
    }

    /**
     * Consume standard output as UTF-8 lines.
     *
     * @param callback callback for each line and its terminator
     * @return this invocation
     */
    public final I outputLines(CheckedBiConsumer<String, String, IOException> callback) {
        return outputLines(StandardCharsets.UTF_8, callback);
    }

    /**
     * Consume standard output as lines. The callback runs on the shared drainer and must return promptly.
     *
     * @param charset  child output charset
     * @param callback callback for each line and its terminator
     * @return this invocation
     */
    public final I outputLines(Charset charset, CheckedBiConsumer<String, String, IOException> callback) {
        requireNonNull(charset);
        requireNonNull(callback);
        outputLines = () -> OutputStreams.lines(charset, callback);
        output = null;
        return self();
    }

    /**
     * Consume standard error as UTF-8 lines.
     *
     * @param callback callback for each line without its terminator
     * @return this invocation
     */
    public final I errorLines(Consumer<String> callback) {
        return errorLines(StandardCharsets.UTF_8, callback);
    }

    /**
     * Consume standard error as lines. The callback runs on the shared drainer and must return promptly.
     *
     * @param charset  child output charset
     * @param callback callback for each line without its terminator
     * @return this invocation
     */
    public final I errorLines(Charset charset, Consumer<String> callback) {
        requireNonNull(callback);
        return errorLines(charset, (line, terminator) -> callback.accept(line));
    }

    /**
     * Consume standard error as UTF-8 lines.
     *
     * @param callback callback for each line and its terminator
     * @return this invocation
     */
    public final I errorLines(CheckedBiConsumer<String, String, IOException> callback) {
        return errorLines(StandardCharsets.UTF_8, callback);
    }

    /**
     * Consume standard error as lines. The callback runs on the shared drainer and must return promptly.
     *
     * @param charset  child output charset
     * @param callback callback for each line and its terminator
     * @return this invocation
     */
    public final I errorLines(Charset charset, CheckedBiConsumer<String, String, IOException> callback) {
        requireNonNull(charset);
        requireNonNull(callback);
        errorLines = () -> OutputStreams.lines(charset, callback);
        error = null;
        return self();
    }

    /**
     * Merge standard error into the standard output pipe.
     *
     * @return this invocation
     */
    public final I mergeError() {
        mergeError = true;
        return self();
    }

    /**
     * Capture child output while it continues to stream to its configured destinations.
     *
     * @return this invocation
     */
    public final I captureOutput() {
        captureOutput = true;
        return self();
    }

    /**
     * Close a launch-owned resource after output drains or launch fails.
     *
     * @param value resource transferred to the invocation when it starts
     * @return this invocation
     */
    public final I closeAfterOutput(Closeable value) {
        outputResource = requireNonNull(value);
        return self();
    }

    /**
     * Set a description for the launch and its diagnostics.
     *
     * @param value description
     * @return this invocation
     */
    public final I description(String value) {
        description = requireNonNull(value);
        return self();
    }

    /**
     * Run a callback before child termination during JVM shutdown.
     *
     * @param value shutdown callback
     * @return this invocation
     */
    public final I beforeShutdown(Runnable value) {
        beforeShutdown = requireNonNull(value);
        return self();
    }

    /**
     * Run a callback after draining the child during JVM shutdown.
     *
     * @param value shutdown callback
     * @return this invocation
     */
    public final I afterShutdown(Runnable value) {
        afterShutdown = requireNonNull(value);
        return self();
    }

    /**
     * Set the default timeout for {@link Monitor#await()}.
     *
     * @param value maximum completion wait
     * @return this invocation
     */
    public final I timeout(Duration value) {
        timeoutNanos = requireTimeoutNanos(value);
        return self();
    }

    /**
     * Prepare and launch the process. The caller owns the returned monitor.
     *
     * @return process monitor
     * @throws IOException if launch fails
     */
    public final Monitor start() throws IOException {
        Closeable resource = outputResource;
        ProcessBuilder process;
        Console launchConsole;
        OutputStream lineOutput = null;
        OutputStream stderr;
        try {
            process = prepareProcess();
            launchConsole = Console.create(console, output, error);
            if (outputLines != null) {
                lineOutput = outputLines.get();
            }
            stderr = errorLines == null || process.redirectErrorStream() ? null : errorLines.get();
        } catch (RuntimeException | Error e) {
            closeOnFailure(lineOutput, e);
            closeOnFailure(resource, e);
            throw e;
        }

        Closeable resources = new OutputResources(lineOutput, stderr, resource);
        ProcessMonitor monitor = new ProcessMonitor(process, description, launchConsole, captureOutput,
                beforeShutdown, afterShutdown, resources, timeoutNanos);
        monitor.start(lineOutput, stderr);
        return monitor;
    }

    private static void closeOnFailure(Closeable resource, Throwable failure) {
        try {
            if (resource != null) {
                resource.close();
            }
        } catch (IOException | RuntimeException | Error e) {
            if (e != failure) {
                failure.addSuppressed(e);
            }
        }
    }

    private ProcessBuilder prepareProcess() {
        ProcessBuilder process = new ProcessBuilder()
                .redirectInput(input)
                .redirectErrorStream(mergeError);
        if (directory != null) {
            process.directory(directory.toFile());
        }
        Map<String, String> child = process.environment();
        child.putAll(environment);
        process.command(List.copyOf(prepare(child)));
        for (int i = pathPrefixes.size() - 1; i >= 0; i--) {
            prependPath(child, pathPrefixes.get(i));
        }
        return process;
    }

    /**
     * Owns a started child process and its output. Close the monitor to stop the child and finish draining.
     */
    public interface Monitor extends AutoCloseable {
        /**
         * Get the working directory of the process.
         *
         * @return working directory
         */
        Path directory();

        /**
         * Check if the direct child is alive.
         *
         * @return whether the child is alive
         */
        boolean isAlive();

        /**
         * Get captured standard output.
         *
         * @return standard output snapshot
         */
        String stdOut();

        /**
         * Get captured standard error.
         *
         * @return standard error snapshot
         */
        String stdErr();

        /**
         * Get combined captured output with ANSI escapes retained.
         *
         * @return combined output snapshot
         */
        String output();

        /**
         * Get combined captured output with ANSI escapes removed.
         *
         * @return plain combined output snapshot
         */
        String plainOutput();

        /**
         * Wait for successful exit using the invocation's default timeout, if configured.
         *
         * @return this monitor
         * @throws ProcessException     if the child fails or the wait times out
         * @throws InterruptedException if interrupted
         */
        Monitor await() throws ProcessException, InterruptedException;

        /**
         * Wait for successful exit with an explicit timeout.
         *
         * @param timeout maximum wait
         * @return this monitor
         * @throws ProcessException     if the child fails or the wait times out
         * @throws InterruptedException if interrupted
         */
        Monitor await(Duration timeout) throws ProcessException, InterruptedException;

        /**
         * Wait for a readiness condition for up to five minutes.
         *
         * @param strategy readiness condition
         * @return this monitor
         * @throws ProcessException     if the child exits before readiness or the wait times out
         * @throws InterruptedException if interrupted
         */
        Monitor await(WaitStrategy strategy) throws ProcessException, InterruptedException;

        /**
         * Wait for a readiness condition with an explicit timeout.
         *
         * @param strategy readiness condition
         * @param timeout  maximum wait
         * @return this monitor
         * @throws ProcessException     if the child exits before readiness or the wait times out
         * @throws InterruptedException if interrupted
         */
        Monitor await(WaitStrategy strategy, Duration timeout) throws ProcessException, InterruptedException;

        /**
         * Wait for exit and drain the child's available output.
         *
         * @return exit code
         * @throws InterruptedException if interrupted
         */
        int awaitExit() throws InterruptedException;

        /**
         * Wait for exit and drain the child's available output with an explicit timeout.
         *
         * @param timeout maximum wait
         * @return exit code
         * @throws ProcessTimeoutException if the wait times out
         * @throws InterruptedException    if interrupted
         */
        int awaitExit(Duration timeout) throws ProcessTimeoutException, InterruptedException;

        /**
         * Stop the child and finish draining its output.
         */
        @Override
        void close();
    }

    private static final class OutputResources implements Closeable {
        private final OutputStream stdout;
        private final OutputStream stderr;
        private final Closeable resource;

        OutputResources(OutputStream stdout, OutputStream stderr, Closeable resource) {
            this.stdout = stdout;
            this.stderr = stderr;
            this.resource = resource;
        }

        @Override
        public void close() throws IOException {
            CloseFailures failures = new CloseFailures();
            closeResource(stdout, failures);
            closeResource(stderr, failures);
            closeResource(resource, failures);
            failures.throwIfAny();
        }

        private static void closeResource(Closeable resource, CloseFailures failures) {
            try {
                if (resource != null) {
                    resource.close();
                }
            } catch (IOException | RuntimeException | Error e) {
                failures.add(e);
            }
        }
    }

    /**
     * A failure while waiting for a started process.
     */
    public static class ProcessException extends Exception {
        private final transient Monitor process;

        ProcessException(ProcessMonitor process, String reason) {
            super(process.failureMessage(reason));
            this.process = process;
        }

        /**
         * Get the process and any captured output.
         *
         * @return process handle
         */
        public Monitor process() {
            return process;
        }
    }

    /**
     * A child exit with a nonzero status.
     */
    public static final class ProcessFailedException extends ProcessException {
        private final int exitCode;

        ProcessFailedException(ProcessMonitor process, int exitCode) {
            super(process, "failed with exit code " + exitCode);
            this.exitCode = exitCode;
        }

        /**
         * Get the child exit code.
         *
         * @return exit code
         */
        public int exitCode() {
            return exitCode;
        }
    }

    /**
     * A process wait that exceeded its deadline.
     */
    public static final class ProcessTimeoutException extends ProcessException {
        ProcessTimeoutException(ProcessMonitor process, String reason) {
            super(process, reason);
        }
    }
}
