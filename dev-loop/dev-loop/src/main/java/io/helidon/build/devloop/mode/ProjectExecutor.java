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
import java.util.List;
import java.util.stream.Collectors;

import io.helidon.build.common.JavaInvocation;
import io.helidon.build.common.ProcessInvocation;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.TerminalControl;
import io.helidon.build.devloop.Project;

/**
 * Project executor.
 */
public class ProjectExecutor {

    private static final Console CONSOLE = Console.global();
    private static final long ERROR_MESSAGES_DONE_NANOS = 100 * 1000;
    private static final List<String> EXIT_MESSAGE_FRAGMENTS = List.of(
            "JDWP exit error",
            "BindException: Address already in use",
            "--enable-preview"
    );
    private final TerminalControl terminal;
    private final Project project;
    private final String prefix;
    private ProcessInvocation.Monitor process;
    private final List<String> appJvmArgs;
    private final List<String> appArgs;
    private volatile boolean hasExitMessage;
    private volatile long lastErrorMessageTime;

    /**
     * Create an executor from a project.
     *
     * @param project    The project.
     * @param prefix     The log prefix.
     * @param appJvmArgs The application JVM arguments.
     * @param appArgs    The application arguments.
     */
    public ProjectExecutor(Project project,
                           String prefix,
                           List<String> appJvmArgs,
                           List<String> appArgs) {
        this.project = project;
        this.appJvmArgs = appJvmArgs;
        this.appArgs = appArgs;
        this.terminal = TerminalControl.create(CONSOLE.out());
        this.prefix = String.format("%s$(CYAN! %s) ",
                prefix == null ? "" : prefix,
                Ansi.escape(project.name()));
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
        lastErrorMessageTime = 0;
        try {
            CONSOLE.out().renderLine(prefix + "$(GREEN! starting)");
            CONSOLE.out().flush();
            Console.Output stderr = CONSOLE.err();
            process = JavaInvocation.create()
                    .directory(project.root().path())
                    // faster startup but longer warmup to peak performance
                    .jvmArgs("-XX:TieredStopAtLevel=1", "-XX:CICompilerCount=2", "-cp", classPathString())
                    .jvmArgs(appJvmArgs)
                    .mainClass(project.mainClassName())
                    .args(appArgs)
                    .afterShutdown(terminal::reset)
                    .errorLines((line, terminator) -> {
                        observeStdErr(line);
                        stderr.print(line + terminator);
                        stderr.flush();
                    })
                    .start();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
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
        if (process != null) {
            if (verbose) {
                CONSOLE.out().render(prefix + "$(bold,yellow stopping)");
            }
            try {
                process.close();
            } finally {
                process = null;
            }
            if (verbose) {
                CONSOLE.out().render(prefix + "$(RED! stopped)");
            }
        }
    }

    /**
     * Check if project is running.
     *
     * @return {@code true} if running.
     */
    public boolean isRunning() {
        return process != null
               && process.isAlive();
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
                .map(File::getAbsolutePath)
                .collect(Collectors.toList());
        return paths.stream().reduce("", (s1, s2) -> s1 + File.pathSeparator + s2);
    }
}
