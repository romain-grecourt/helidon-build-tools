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

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.devloop.BuildExecutor;
import io.helidon.build.devloop.BuildLoop;
import io.helidon.build.devloop.BuildMonitor;
import io.helidon.build.devloop.BuildType;
import io.helidon.build.devloop.ChangeType;
import io.helidon.build.devloop.Project;
import io.helidon.build.devloop.ProjectSupplier;
import io.helidon.build.devloop.maven.DevLoopBuildConfig;
import io.helidon.build.devloop.maven.EmbeddedMavenExecutor;

import static io.helidon.build.devloop.BuildMonitor.NextAction.CONTINUE;
import static io.helidon.build.devloop.BuildMonitor.NextAction.EXIT;
import static io.helidon.build.devloop.BuildMonitor.NextAction.WAIT_FOR_CHANGE;
import static io.helidon.build.devloop.BuildType.Incremental;
import static java.util.Objects.requireNonNull;

/**
 * A development loop that manages application lifecycle based on events from a {@link BuildLoop}.
 */
public class DevLoop {
    private final boolean terminalMode;
    private final Console console;
    private final BuildExecutor buildExecutor;
    private final ProjectSupplier projectSupplier;
    private final boolean initialClean;

    /**
     * Create a dev loop.
     * @param rootDir Project's root.
     * @param projectSupplier Project supplier.
     * @param initialClean Clean flag.
     * @param terminalMode {@code true} for terminal output.
     * @param appJvmArgs The application JVM arguments.
     * @param appArgs The application arguments.
     * @param config The build config.
     */
    public DevLoop(Path rootDir,
                   ProjectSupplier projectSupplier,
                   boolean initialClean,
                   boolean terminalMode,
                   List<String> appJvmArgs,
                   List<String> appArgs,
                   DevLoopBuildConfig config) {
        this(rootDir, projectSupplier, initialClean, terminalMode, appJvmArgs, appArgs, config, Console.global());
    }

    /**
     * Create a dev loop with captured output configuration.
     *
     * @param rootDir Project's root.
     * @param projectSupplier Project supplier.
     * @param initialClean Clean flag.
     * @param terminalMode {@code true} for terminal output.
     * @param appJvmArgs The application JVM arguments.
     * @param appArgs The application arguments.
     * @param config The build config.
     * @param console console used for application and terminal output
     */
    public DevLoop(Path rootDir,
                   ProjectSupplier projectSupplier,
                   boolean initialClean,
                   boolean terminalMode,
                   List<String> appJvmArgs,
                   List<String> appArgs,
                   DevLoopBuildConfig config,
                   Console console) {
        this(rootDir, projectSupplier, initialClean, terminalMode, appJvmArgs, appArgs, config, console, false);
    }

    /**
     * Create a dev loop with optional inheritance of enclosing Maven logging destinations.
     *
     * @param rootDir project root
     * @param projectSupplier project supplier
     * @param initialClean initial clean flag
     * @param terminalMode whether to use terminal output
     * @param appJvmArgs application JVM arguments
     * @param appArgs application arguments
     * @param config build configuration
     * @param console console used for application output and diagnostics
     * @param inheritMavenLogging whether embedded builds retain native Maven logging destinations
     */
    public DevLoop(Path rootDir,
                   ProjectSupplier projectSupplier,
                   boolean initialClean,
                   boolean terminalMode,
                   List<String> appJvmArgs,
                   List<String> appArgs,
                   DevLoopBuildConfig config,
                   Console console,
                   boolean inheritMavenLogging) {
        this.terminalMode = terminalMode;
        requireNonNull(console, "console is null");
        this.console = console;
        DevLoopMonitor monitor = new DevLoopMonitor(terminalMode,
                                                    projectSupplier.buildFileName(),
                                                    appJvmArgs,
                                                    appArgs,
                                                    config,
                                                    console);
        this.buildExecutor = new EmbeddedMavenExecutor(rootDir, monitor, inheritMavenLogging);
        this.initialClean = initialClean;
        this.projectSupplier = projectSupplier;
    }

    /**
     * Start the dev loop.
     *
     * @param maxWaitInSeconds Max seconds to wait.
     * @throws Exception If a problem is found.
     */
    public void start(int maxWaitInSeconds) throws Exception {
        BuildLoop loop = newLoop(buildExecutor, initialClean);
        run(loop, maxWaitInSeconds);
    }

    static class DevLoopMonitor implements BuildMonitor {
        private static final int ON_READY_DELAY = 1000;
        private static final int BUILD_FAIL_DELAY = 1000;
        private static final String LOG_PREFIX = "| ";

        private final boolean terminalMode;
        private final String buildFileName;
        private ProjectExecutor projectExecutor;
        private ChangeType lastChangeType;
        private long buildStartTime;
        private final List<String> appJvmArgs;
        private final List<String> appArgs;
        private final AtomicInteger remainingFullBuildFailures;
        private final AtomicInteger remainingIncrementalBuildFailures;
        private final AtomicInteger remainingApplicationFailures;
        private final Console console;

        private DevLoopMonitor(boolean terminalMode,
                               String buildFileName,
                               List<String> appJvmArgs,
                               List<String> appArgs,
                               DevLoopBuildConfig config,
                               Console console) {
            this.terminalMode = terminalMode;
            this.buildFileName = buildFileName;
            this.appJvmArgs = appJvmArgs;
            this.appArgs = appArgs;
            this.remainingFullBuildFailures = new AtomicInteger(config.fullBuild().maxBuildFailures());
            this.remainingIncrementalBuildFailures = new AtomicInteger(config.incrementalBuild().maxBuildFailures());
            this.remainingApplicationFailures = new AtomicInteger(config.maxApplicationFailures());
            this.console = console;
            }

        @Override
        public ConsoleOutput stdOut() {
            return console.out();
        }

        @Override
        public ConsoleOutput stdErr() {
            return console.err();
        }

        private void header() {
            if (terminalMode) {
                Logger.global().info("$(bold helidon dev)");
            } else {
                Logger.global().info();
            }
        }

        @Override
        public void onStarted() {
            header();
        }

        @Override
        public void onCycleStart(int cycleNumber) {
        }

        private void log(String message, Object... args) {
            if (terminalMode) {
                Logger.global().info(LOG_PREFIX + message, args);
            } else {
                Logger.global().info(message, args);
            }
        }

        @Override
        public void onChanged(int cycleNumber, ChangeType type) {
            header();
            log("$(BLUE %s changed)", type);
            lastChangeType = type;
            ensureStop();
        }

        @Override
        public void onBuildStart(int cycleNumber, BuildType type) {
            if (type == BuildType.Skipped) {
                log("$(BLUE up to date)");
            } else {
                String operation = cycleNumber == 0 ? "building" : "rebuilding";
                if (type == Incremental) {
                    log("$(BLUE %s) (%s)", operation, type);
                } else {
                    log("$(BLUE %s)", operation);
                }
                buildStartTime = System.currentTimeMillis();
            }
        }

        @Override
        public void onBuildSuccess(int cycleNumber, BuildType type) {
            if (type != BuildType.Skipped) {
                long elapsedTime = System.currentTimeMillis() - buildStartTime;
                float elapsedSeconds = elapsedTime / 1000F;
                String operation = cycleNumber == 0 ? "build" : "rebuild";
                log("$(BLUE %s completed) (%.1f seconds)", operation, elapsedSeconds);
            }
        }

        @Override
        public long onBuildFail(int cycleNumber, BuildType type, Throwable error) {
            return onFailure("build failed", type, lastChangeType) ? BUILD_FAIL_DELAY : -1L;
        }

        private boolean onFailure(String controlMessage, BuildType buildType, ChangeType changeType) {
            stop(controlMessage);
            if (hasRemainingFailures(buildType)) {
                String message;
                if (changeType == ChangeType.BuildFile) {
                    message = String.format("waiting for %s changes", buildFileName);
                } else if (changeType == ChangeType.SourceFile) {
                    message = "waiting for source file changes";
                } else {
                    message = "waiting for changes";
                }
                log("$(YELLOW %s)", message);
                return true;
            } else {
                log("$(YELLOW exiting, max failures reached)");
                return false;
            }
        }

        private void stop(String controlMessage) {
            Logger.global().info();
            log("$(RED %s)", controlMessage);
            ensureStop();
        }

        private boolean hasRemainingFailures(BuildType type) {
            AtomicInteger remaining;
            if (type == null) {
                remaining = remainingApplicationFailures;
            } else {
                remaining = type == Incremental ? remainingIncrementalBuildFailures : remainingFullBuildFailures;
            }
            return remaining.decrementAndGet() > 0;
        }

        @Override
        public long onReady(int cycleNumber, Project project) {
            if (projectExecutor == null) {
                projectExecutor = new ProjectExecutor(project,
                                                      terminalMode ? LOG_PREFIX : null,
                                                      appJvmArgs,
                                                      appArgs,
                                                      console);
                projectExecutor.start();
            }
            return ON_READY_DELAY;
        }

        @Override
        public NextAction onCycleEnd(int cycleNumber) {
            if (projectExecutor == null) {
                return CONTINUE;
            } else if (projectExecutor.isRunning()) {
                return CONTINUE;
            } else if (projectExecutor.shouldExit()) {
                stop("failed");
                return EXIT;
            } else if (projectExecutor.hasStdErrMessage()) {
                if (onFailure("failed", null, null)) {
                    return WAIT_FOR_CHANGE;
                } else {
                    return EXIT;
                }
            } else {
                return CONTINUE;
            }
        }

        @Override
        public void onLoopFail(int cycleNumber, Throwable error) {
            Logger.global().info();
            log("$(RED loop failed) %s", error.getMessage());
        }

        @Override
        public void onStopped() {
            ensureStop();
        }

        private void ensureStop() {
            if (projectExecutor != null) {
                final ProjectExecutor executor = projectExecutor;
                projectExecutor = null;
                executor.stop();
            }
        }
    }

    private BuildLoop newLoop(BuildExecutor executor, boolean initialClean) {
        return BuildLoop.builder()
                        .console(console)
                        .buildExecutor(executor)
                        .clean(initialClean)
                        .watchBinariesOnly(false)
                        .projectSupplier(projectSupplier)
                        .build();
    }

    private void run(BuildLoop loop, int maxWaitSeconds) throws InterruptedException, TimeoutException {
        if (terminalMode) {
            Logger.global().info("loop started");
        }
        loop.start();
        Logger.global().debug("Waiting up to %d seconds for build loop completion", maxWaitSeconds);
        if (!loop.waitForStopped(maxWaitSeconds, TimeUnit.SECONDS)) {
            loop.stop(0L);
            throw new TimeoutException("While waiting for loop completion");
        }
    }
}
