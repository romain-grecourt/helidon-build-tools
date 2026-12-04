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
package io.helidon.build.common.maven;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.Requirements;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;

import static io.helidon.build.common.FileUtils.findExecutableInPath;
import static io.helidon.build.common.FileUtils.javaHome;
import static io.helidon.build.common.FileUtils.listFiles;
import static io.helidon.build.common.FileUtils.requireDirectory;
import static io.helidon.build.common.FileUtils.requireJavaExecutable;
import static io.helidon.build.common.OSType.CURRENT_OS;
import static java.io.File.pathSeparatorChar;
import static java.util.Objects.requireNonNull;

/**
 * Executes maven in a separate process.
 */
public class MavenCommand {

    private static final Logger LOG = Logger.global();
    private static final String EOL = System.lineSeparator();
    private static final String HELIDON_CHILD_PROCESS_PROPERTY = "helidon.child.process";
    private static final String LEGACY_ANSI_FORCE_PROPERTY = "jansi.force";
    private static final boolean IS_HELIDON_CHILD_PROCESS = Boolean.getBoolean(HELIDON_CHILD_PROCESS_PROPERTY);
    private static final String MAVEN_BINARY_NAME = CURRENT_OS.mavenExec();
    private static final String MAVEN_HOME_VAR = "MAVEN_HOME";
    private static final String MVN_HOME_VAR = "MVN_HOME";
    private static final String MAVEN_CORE_PREFIX = "maven-core";
    private static final String MAVEN_SHIM_TARGET = "libexec/bin/mvn";
    private static final String JAR_SUFFIX = ".jar";
    private static final String MAVEN_DOWNLOAD_URL = "https://maven.apache.org/download.cgi";
    private static final AtomicReference<Path> MAVEN_EXECUTABLE = new AtomicReference<>();
    private static final AtomicReference<Path> MAVEN_HOME = new AtomicReference<>();
    private static final AtomicReference<MavenVersion> MAVEN_VERSION = new AtomicReference<>();
    private static final String VERSION_ERROR = "$(RED Found Maven version %s.)"
                                                + EOL
                                                + "$(bold Version) $(GREEN %s) $(bold or later is required.) "
                                                + "Please update from %s and prepend your PATH or set the MAVEN_HOME or MVN_HOME "
                                                + "environment variable.";

    private final String name;
    private final ProcessBuilder processBuilder;
    private final int maxWaitSeconds;
    private final Console console;
    private final Runnable beforeShutdown;
    private final Runnable afterShutdown;

    /**
     * Returns a new builder.
     *
     * @return The builder.
     */
    public static Builder builder() {
        return new Builder();
    }

    private MavenCommand(Builder builder) {
        this.name = builder.description;
        this.processBuilder = builder.processBuilder;
        this.maxWaitSeconds = builder.maxWaitSeconds;
        this.console = builder.console;
        this.beforeShutdown = builder.beforeShutdown;
        this.afterShutdown = builder.afterShutdown;
    }

    /**
     * Get the command.
     * @return command
     */
    public List<String> command() {
        return processBuilder.command();
    }

    /**
     * Finds the {@code mvn} executable. Searches using the following, in order:
     * <ol>
     *     <li>The {@code MAVEN_HOME} environment variable</li>
     *     <li>The {@code MVN_HOME} environment variable</li>
     *     <li>The {@code PATH} environment variable</li>
     * </ol>
     *
     * @return The path.
     * @throws IllegalStateException if not found.
     */
    public static Path mavenExecutable() {
        if (MAVEN_EXECUTABLE.get() == null) {
            Path maven;
            Optional<Path> path = findExecutableInPath(MAVEN_BINARY_NAME);
            if (path.isPresent()) {
                maven = path.get();
            } else {
                maven = toMavenExecutable(MAVEN_HOME_VAR);
                if (maven == null) {
                    maven = toMavenExecutable(MVN_HOME_VAR);
                    if (maven == null) {
                        throw new IllegalStateException(MAVEN_BINARY_NAME + " not found. Please add it to "
                                                        + "your PATH or set either the MAVEN_HOME or "
                                                        + "MVN_HOME environment variables.");
                    }
                }
            }
            try {
                maven = maven.toRealPath();
                Path shimmed = maven.getParent().getParent().resolve(MAVEN_SHIM_TARGET);
                if (Files.exists(shimmed)) {
                    maven = shimmed;
                }
                MAVEN_EXECUTABLE.set(maven.toRealPath());
            } catch (IOException ex) {
                throw new IllegalStateException(ex.getMessage());
            }
        }
        return MAVEN_EXECUTABLE.get();
    }

    /**
     * Returns the Maven home directory.
     *
     * @return The directory.
     * @throws IllegalStateException if not found.
     */
    public static Path mavenHome() {
        if (MAVEN_HOME.get() == null) {
            MAVEN_HOME.set(mavenExecutable().getParent().getParent());
        }
        return MAVEN_HOME.get();
    }

    /**
     * Returns the version of the {@code mvn} executable found via {@link MavenCommand#mavenExecutable()}.
     *
     * @return The version.
     * @throws IllegalStateException if executable not found.
     */
    public static MavenVersion installedVersion() {
        if (MAVEN_VERSION.get() == null) {
            final Path mavenHome = mavenHome();
            final Path libDir = requireDirectory(mavenHome.resolve("lib"));
            final List<Path> jars = listFiles(libDir, name -> name.startsWith(MAVEN_CORE_PREFIX) && name.endsWith(JAR_SUFFIX));
            if (jars.isEmpty()) {
                throw new IllegalStateException(MAVEN_CORE_PREFIX + "* not found in " + libDir);
            }
            final Path jarFile = jars.get(0);
            final String fileName = jarFile.getFileName().toString();
            final String versionStr = jarVersion(jarFile)
                    .orElse(fileName.substring(MAVEN_CORE_PREFIX.length() + 1, fileName.length() - JAR_SUFFIX.length()));
            final MavenVersion version = MavenVersion.toMavenVersion(versionStr);
            MAVEN_VERSION.set(version);
        }
        return MAVEN_VERSION.get();
    }

    /**
     * Find the implementation version from the manifest file.
     *
     * @param jarFilePath Jar file to look for version in
     * @return version or empty optional
     */
    public static Optional<String> jarVersion(Path jarFilePath) {
        try (JarFile jarFile = new JarFile(jarFilePath.toFile())) {
            return Optional.of(jarFile
                    .getManifest()
                    .getMainAttributes()
                    .getValue("Implementation-Version"));
        } catch (Throwable t) {
            return Optional.empty();
        }
    }

    /**
     * Check that thee installed Maven version is at least the given minimum.
     *
     * @param requiredMinimumVersion The required minimum version.
     * @throws IllegalStateException If the installed version does not meet the requirement.
     */
    public static void requireMavenVersion(MavenVersion requiredMinimumVersion) {
        requireMavenVersion(requiredMinimumVersion, LOG);
    }

    /**
     * Check that the installed Maven version is at least the given minimum.
     *
     * @param requiredMinimumVersion required minimum version
     * @param log scoped log
     * @throws IllegalStateException if the installed version does not meet the requirement
     */
    public static void requireMavenVersion(MavenVersion requiredMinimumVersion, Logger log) {
        requireNonNull(log, "log is null");
        // This catches if we can find the mvn executable or not. We want to
        // catch this error independently of getting the maven version (since
        // getting the maven version is fragile).
        Path executable = mavenExecutable();
        log.debug("Found maven executable " + executable);

        MavenVersion installed;
        try {
            installed = installedVersion();
        } catch (Exception ex) {
            // Could not determine the Maven version. The code to do so is fragile and is known
            // not to work in some environments (especially where shims are involved). So
            // don't fail if we can't determine the maven version.
            log.debug("Could not determine Maven version: " + ex
                    + " Assuming version is acceptable.");
            return;
        }
        // If we were able to determine the maven version, go ahead and make sure it is acceptable.
        Requirements.require(installed.isGreaterThanOrEqualTo(requiredMinimumVersion),
                VERSION_ERROR, installed, requiredMinimumVersion, MAVEN_DOWNLOAD_URL);
    }

    /**
     * Start the command.
     *
     * @return ProcessMonitor
     * @throws IOException if an IO error occurs
     */
    public ProcessMonitor start() throws Exception {
        // Fork process and wait for its completion
        if (name != null) {
            console.logger().info("$(bold %s)", name);
        }
        return ProcessMonitor.builder()
                             .processBuilder(processBuilder)
                             .console(console)
                             .beforeShutdown(beforeShutdown)
                             .afterShutdown(afterShutdown)
                             .build()
                             .start();
    }

    /**
     * Executes the command.
     *
     * @throws Exception if an error occurs.
     */
    public void execute() throws Exception {
        start().waitForCompletion(maxWaitSeconds, TimeUnit.SECONDS);
    }

    private static Path toMavenExecutable(String mavenHomeEnvVar) {
        Path mavenHome = envVarPath(mavenHomeEnvVar);
        if (mavenHome != null) {
            if (Files.isDirectory(mavenHome)) {
                Path executable = mavenHome.resolve("bin").resolve(MAVEN_BINARY_NAME);
                if (Files.exists(executable) && (!CURRENT_OS.isPosix() || Files.isExecutable(executable))) {
                    return executable;
                }
            }
        }
        return null;
    }

    private static Path envVarPath(String var) {
        final String path = System.getenv(var);
        return path == null ? null : Paths.get(path);
    }

    /**
     * {@link MavenCommand} builder.
     */
    @SuppressWarnings("unused")
    public static class Builder {
        private static final String DEFAULT_MAVEN_EXEC = CURRENT_OS.mavenExec();
        private static final String PATH_VAR = "PATH";
        private static final String JAVA_HOME_VAR = "JAVA_HOME";
        private static final String MAVEN_OPTS_VAR = "MAVEN_OPTS";
        private static final String MAVEN_DEBUG_OPTS_VAR = "MAVEN_DEBUG_OPTS";
        private static final int SECONDS_PER_YEAR = 365 * 24 * 60 * 60;
        private static final String DEBUG_OPT_PREFIX = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=*:";
        private static final MavenVersion DEFAULT_MINIMUM = MavenVersion.toMavenVersion("3.6.0");
        private static final String DEBUG_PORT_PROPERTY = "mvn.debug.port";
        private static final String CHILD_DEBUG_PORT_PROPERTY = "mvn.child.debug.port";
        private static final int DEFAULT_DEBUG_PORT = Integer.getInteger(DEBUG_PORT_PROPERTY, 0);
        private static final int DEFAULT_CHILD_DEBUG_PORT = Integer.getInteger(CHILD_DEBUG_PORT_PROPERTY, 0);
        private String description;
        private Path directory;
        private List<String> mavenArgs;
        private int debugPort;
        private int maxWaitSeconds;
        private Console console = Console.global();
        private Runnable beforeShutdown = () -> {};
        private Runnable afterShutdown = () -> {};
        private MavenVersion requiredMinimumVersion;
        private ProcessBuilder processBuilder;
        private Path executable;

        private Builder() {
            this.mavenArgs = new ArrayList<>();
            this.debugPort = IS_HELIDON_CHILD_PROCESS ? DEFAULT_CHILD_DEBUG_PORT : DEFAULT_DEBUG_PORT;
            this.maxWaitSeconds = SECONDS_PER_YEAR;
            this.requiredMinimumVersion = DEFAULT_MINIMUM;
        }

        /**
         * Sets the minimum Maven version required. Defaults to {@code 3.5.4}.
         *
         * @param requiredMinimumVersion The version.
         * @return This instance, for chaining.
         */
        public Builder requiredMinimumVersion(MavenVersion requiredMinimumVersion) {
            this.requiredMinimumVersion = requireNonNull(requiredMinimumVersion);
            return this;
        }

        /**
         * Sets the command description.
         *
         * @param description The description.
         * @return This instance, for chaining.
         */
        public Builder description(String description) {
            this.description = requireNonNull(description);
            return this;
        }

        /**
         * Sets the project directory.
         *
         * @param directory The directory.
         * @return This instance, for chaining.
         */
        public Builder directory(File directory) {
            return directory(directory.toPath());
        }

        /**
         * Sets the project directory.
         *
         * @param directory The directory.
         * @return This instance, for chaining.
         */
        public Builder directory(Path directory) {
            this.directory = requireDirectory(directory);
            return this;
        }

        /**
         * Add a Maven argument.
         *
         * @param argument The argument.
         * @return This instance, for chaining.
         */
        public Builder addArgument(String argument) {
            this.mavenArgs.add(requireNonNull(argument));
            return this;
        }

        /**
         * Add Maven arguments.
         *
         * @param arguments The arguments.
         * @return This instance, for chaining.
         */
        public Builder addArguments(List<String> arguments) {
            this.mavenArgs.addAll(requireNonNull(arguments));
            return this;
        }

        /**
         * Add an optional Maven argument.
         *
         * @param argument The argument, may be {@code null}.
         * @return This instance, for chaining.
         */
        public Builder addOptionalArgument(String argument) {
            if (argument != null) {
                addArgument(argument);
            }
            return this;
        }

        /**
         * Sets the Maven arguments.
         *
         * @param arguments The arguments.
         * @return This instance, for chaining.
         */
        public Builder arguments(List<String> arguments) {
            this.mavenArgs = requireNonNull(arguments);
            return this;
        }

        /**
         * Set the console owning Maven process I/O and diagnostics.
         * @param console console
         * @return this builder
         */
        public Builder console(Console console) {
            this.console = requireNonNull(console);
            return this;
        }

        /**
         * Enables attaching a debugger on the given port.
         *
         * @param debugPort The port.
         * @return This instance, for chaining.
         */
        public Builder debugPort(int debugPort) {
            this.debugPort = debugPort;
            return this;
        }

        /**
         * Sets the before shutdown callback.
         *
         * @param beforeShutdown a callback invoked before the process is stopped by the shutdown hook
         * @return This builder.
         */
        public Builder beforeShutdown(Runnable beforeShutdown) {
            this.beforeShutdown = beforeShutdown;
            return this;
        }

        /**
         * Sets the after shutdown callback.
         *
         * @param afterShutdown a callback invoked after the process is stopped by the shutdown hook
         * @return This builder.
         */
        public Builder afterShutdown(Runnable afterShutdown) {
            this.afterShutdown = afterShutdown;
            return this;
        }

        /**
         * Sets the maven executable path to be used for command execution.
         *
         * @param mvn the maven executable path
         * @return This builder.
         */
        public Builder executable(Path mvn) {
            executable = mvn;
            return this;
        }

        /**
         * Sets the maximum number of seconds to wait for the command to complete.
         *
         * @param maxWaitSeconds The seconds.
         * @return This instance, for chaining.
         */
        public Builder maxWaitSeconds(int maxWaitSeconds) {
            this.maxWaitSeconds = maxWaitSeconds;
            return this;
        }

        /**
         * Return the command.
         *
         * @return The command.
         */
        public MavenCommand build() {
            boolean ansi = console.ansi();
            Logger.Level level = console.logger().level();
            prepare();

            // Create the command

            List<String> command = new ArrayList<>();
            command.add(executable == null ? DEFAULT_MAVEN_EXEC : executable.toString());
            command.addAll(mavenArgs);
            if (level == Logger.Level.DEBUG) {
                command.add("--debug");
            }
            command.add("-D" + Logger.LEVEL_PROPERTY + "=" + level.name());
            command.add("-D" + Console.ANSI_PROPERTY + "=" + ansi);
            command.add("-D" + LEGACY_ANSI_FORCE_PROPERTY + "=" + ansi);
            if (DEFAULT_CHILD_DEBUG_PORT > 0) {
                command.add("-D" + CHILD_DEBUG_PORT_PROPERTY + "=" + DEFAULT_CHILD_DEBUG_PORT);
            }
            if (!ansi) {
                command.add("--batch-mode");
            }

            // Create the process builder

            processBuilder = new ProcessBuilder()
                    .directory(directory.toFile())
                    .command(command);

            // Ensure we use the current Maven version

            Map<String, String> env = processBuilder.environment();
            env.computeIfAbsent(JAVA_HOME_VAR, key -> javaHome());
            String mavenPath = mavenExecutable().getParent().toString();
            env.entrySet().stream()
                    .filter(e -> e.getKey().equalsIgnoreCase(PATH_VAR))
                    .forEach(e -> env.put(e.getKey(), mavenPath + pathSeparatorChar + e.getValue()));

            // Add debug options to MAVEN_OPTS, if needed
            env.computeIfPresent(MAVEN_DEBUG_OPTS_VAR, (k, v) -> "");
            String mavenOpts = removeDebugOption(env.get(MAVEN_OPTS_VAR));
            if (debugPort > 0) {
                mavenOpts = addMavenOption(DEBUG_OPT_PREFIX + debugPort, mavenOpts);
            }

            // Ensure that the ANSI configuration in the child process is set correctly.
            // Must use MAVEN_OPTS since properties are checked prior to maven's processing of the command-line -D options.

            mavenOpts = addMavenOption("-D" + HELIDON_CHILD_PROCESS_PROPERTY + "=true", mavenOpts);
            mavenOpts = addMavenOption("-D" + Console.ANSI_PROPERTY + "=" + ansi, mavenOpts);
            mavenOpts = addMavenOption("-D" + LEGACY_ANSI_FORCE_PROPERTY + "=" + ansi, mavenOpts);

            env.put(MAVEN_OPTS_VAR, mavenOpts);

            return new MavenCommand(this);
        }

        private static String addMavenOption(String option, String mavenOpts) {
            return mavenOpts == null ? option : mavenOpts.trim() + " " + option;
        }

        private static String removeDebugOption(String mavenOpts) {
            if (mavenOpts != null) {
                if (mavenOpts.contains(DEBUG_OPT_PREFIX)) {
                    mavenOpts = Arrays.stream(mavenOpts.trim().split(" "))
                                      .filter(opt -> !opt.startsWith(DEBUG_OPT_PREFIX))
                                      .collect(Collectors.joining(" "));
                }
            }
            return mavenOpts;
        }

        private void prepare() {
            if (executable == null) {
                try (Console.Binding ignored = Console.bind(console)) {
                    requireMavenVersion(requiredMinimumVersion);
                }
            }
            requireNonNull(directory, "directory required");
            requireJavaExecutable();
        }
    }
}
