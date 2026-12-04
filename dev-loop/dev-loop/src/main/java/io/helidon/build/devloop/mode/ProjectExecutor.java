/*
 * Copyright (c) 2020, 2026 Oracle and/or its affiliates.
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

package io.helidon.build.devloop.mode;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

import io.helidon.build.common.JavaProcessBuilder;
import io.helidon.build.common.OSType;
import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.TerminalControl;
import io.helidon.build.devloop.Project;

/**
 * Project executor.
 */
public class ProjectExecutor {

    private static final String JAVA_EXEC = OSType.CURRENT_OS.javaExecutable();
    private static final String JIT_LEVEL_ONE = "-XX:TieredStopAtLevel=1";
    private static final String JIT_TWO_COMPILER_THREADS = "-XX:CICompilerCount=2";
    private static final long ERROR_MESSAGES_DONE_NANOS = 100 * 1000;
    private static final List<String> EXIT_MESSAGE_FRAGMENTS = List.of(
            "JDWP exit error",
            "BindException: Address already in use",
            "--enable-preview"
    );
    private final Console console;
    private final Project project;
    private final String logPrefix;
    private final String name;
    private ProcessMonitor processMonitor;
    private final List<String> appJvmArgs;
    private final List<String> appArgs;
    private volatile boolean hasExitMessage;
    private volatile long lastErrorMessageTime;

    /**
     * Create an executor from a project.
     *
     * @param project The project.
     * @param logPrefix The log prefix.
     * @param appJvmArgs The application JVM arguments.
     * @param appArgs The application arguments.
     */
    public ProjectExecutor(Project project,
                           String logPrefix,
                           List<String> appJvmArgs,
                           List<String> appArgs) {
        this(project, logPrefix, appJvmArgs, appArgs, Console.global());
    }

    /**
     * Create an executor from a project with captured output configuration.
     *
     * @param project The project.
     * @param logPrefix The log prefix.
     * @param appJvmArgs The application JVM arguments.
     * @param appArgs The application arguments.
     * @param console console used for application output
     */
    public ProjectExecutor(Project project,
                           String logPrefix,
                           List<String> appJvmArgs,
                           List<String> appArgs,
                           Console console) {
        this.project = project;
        this.logPrefix = logPrefix;
        this.name = project.name();
        this.appJvmArgs = appJvmArgs;
        this.appArgs = appArgs;
        this.console = java.util.Objects.requireNonNull(console, "console is null");
    }

    /**
     * Get project instance.
     *
     * @return The project.
     */
    public Project project() {
        return project;
    }

    /**
     * Start execution.
     */
    public void start() {
        List<String> command = new ArrayList<>();
        command.add(JAVA_EXEC);
        command.add(JIT_LEVEL_ONE);             // Faster startup but longer warmup to peak perf
        command.add(JIT_TWO_COMPILER_THREADS);  // Faster startup but longer warmup to peak perf
        command.add("-cp");
        command.add(classPathString());
        command.addAll(appJvmArgs);
        command.add(project.mainClassName());
        command.addAll(appArgs);
        start(command);
    }

    /**
     * Stop execution.
     *
     * @throws IllegalStateException If process does not stop before timeout.
     */
    public void stop() {
        stop(false);
    }

    /**
     * Stop execution.
     *
     * @param verbose {@code true} if should log all state changes.
     * @throws IllegalStateException If process does not stop before timeout.
     */
    public void stop(boolean verbose) {
        if (processMonitor != null) {
            if (verbose) {
                stateChanged("bold,yellow", "stopping");
            }
            try {
                processMonitor.stop();
            } finally {
                processMonitor = null;
            }
            if (verbose) {
                stateChanged("bold,bright,red", "stopped");
            }
        }
    }

    /**
     * Check if project is running.
     *
     * @return {@code true} if running.
     */
    public boolean isRunning() {
        return processMonitor != null
                && processMonitor.isAlive();
    }

    /**
     * Check if project has printed a message to {@link System#err} that requires the loop to exit.
     *
     * @return {@code true} if exit is required.
     */
    public boolean shouldExit() {
        if (hasExitMessage) {
            final long elapsedNanos = System.nanoTime() - lastErrorMessageTime;
            return elapsedNanos > ERROR_MESSAGES_DONE_NANOS;
        } else {
            return false;
        }
    }

    /**
     * Check if project has printed to {@link System#err}.
     *
     * @return {@code true} if anything has been printed to {@link System#err}.
     */
    public boolean hasStdErrMessage() {
        return lastErrorMessageTime > 0;
    }

    private void stateChanged(String stateStyle, String state) {
        String styledName = "$(bold,bright,cyan " + escape(name) + ")";
        String styledState = "$(" + stateStyle + " " + escape(state) + ")";
        String message;
        if (logPrefix == null) {
            message = String.format("%s %s", styledName, styledState);
        } else {
            message = String.format("%s%s %s", logPrefix, styledName, styledState);
        }
        console.out().print(message);
    }

    private void start(List<String> command) {
        lastErrorMessageTime = 0;
        ProcessBuilder processBuilder = JavaProcessBuilder.newInstance()
                                                          .directory(project.root().path().toFile())
                                                          .command(command);
        try {
            stateChanged("bold,bright,green", "starting");
            console.out().println();
            console.out().flush();
            this.processMonitor = ProcessMonitor.builder()
                                                .processBuilder(processBuilder)
                                                .afterShutdown(new TerminalControl(console)::reset)
                                                .console(Console.builder(console)
                                                        .error(console.err().lines(line -> {
                                                            observeStdErr(line);
                                                            return true;
                                                        }, line -> line)).build().recording())
                                                .build()
                                                .start();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private void observeStdErr(String line) {
        lastErrorMessageTime = System.nanoTime();
        for (String exitMessageFragment : EXIT_MESSAGE_FRAGMENTS) {
            if (line.contains(exitMessageFragment)) {
                hasExitMessage = true;
                break;
            }
        }
    }

    private String classPathString() {
        List<String> paths = project.classpath().stream()
                                    .map(File::getAbsolutePath).collect(Collectors.toList());
        return paths.stream().reduce("", (s1, s2) -> s1 + File.pathSeparator + s2);
    }

    private static String escape(String value) {
        return value.replace(")", "\\)");
    }
}
