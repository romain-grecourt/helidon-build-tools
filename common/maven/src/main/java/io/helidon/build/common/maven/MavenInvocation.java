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

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.jar.JarFile;
import java.util.stream.Collectors;

import io.helidon.build.common.ProcessInvocation;
import io.helidon.build.common.ansi.AnsiException;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;

import static io.helidon.build.common.FileUtils.findExecutableInPath;
import static io.helidon.build.common.FileUtils.javaHome;
import static io.helidon.build.common.FileUtils.listFiles;
import static io.helidon.build.common.FileUtils.requireDirectory;
import static io.helidon.build.common.FileUtils.requireJavaExecutable;
import static io.helidon.build.common.OSType.CURRENT_OS;
import static java.util.Objects.requireNonNull;

/**
 * Configures a Maven subprocess.
 * Select a working directory before starting the process.
 */
public final class MavenInvocation extends ProcessInvocation<MavenInvocation> {

    private static final Logger LOGGER = Logger.global();
    private static final String EOL = System.lineSeparator();
    private static final String HELIDON_CHILD_PROCESS_PROPERTY = "helidon.child.process";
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

    private static final String JAVA_HOME_VAR = "JAVA_HOME";
    private static final String MAVEN_OPTS_VAR = "MAVEN_OPTS";
    private static final String MAVEN_DEBUG_OPTS_VAR = "MAVEN_DEBUG_OPTS";
    private static final String DEBUG_OPT_PREFIX = "-agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=*:";
    private static final MavenVersion DEFAULT_MINIMUM = MavenVersion.toMavenVersion("3.6.0");
    private static final String DEBUG_PORT_PROPERTY = "mvn.debug.port";
    private static final String CHILD_DEBUG_PORT_PROPERTY = "mvn.child.debug.port";

    private int debugPort = IS_HELIDON_CHILD_PROCESS ? DebugPorts.CHILD : DebugPorts.DEFAULT;
    private Path executable;

    private MavenInvocation() {
        timeout(Duration.ofDays(365));
    }

    /**
     * Create a Maven invocation with the default completion timeout.
     *
     * @return Maven invocation
     */
    public static MavenInvocation create() {
        return new MavenInvocation();
    }

    /**
     * Finds the {@code mvn} executable. Searches using the following, in order:
     * <ol>
     *     <li>The {@code PATH} environment variable</li>
     *     <li>The {@code MAVEN_HOME} environment variable</li>
     *     <li>The {@code MVN_HOME} environment variable</li>
     * </ol>
     *
     * @return The path.
     * @throws IllegalStateException if not found.
     */
    public static Path mavenExecutable() {
        return findMavenExecutable().orElseThrow(() -> new IllegalStateException(MAVEN_BINARY_NAME
                + " not found. Please add it to your PATH or set either the MAVEN_HOME or MVN_HOME environment variables."));
    }

    /**
     * Returns the Maven home directory.
     *
     * @return The directory.
     * @throws IllegalStateException if not found.
     */
    public static Path mavenHome() {
        if (MAVEN_HOME.get() == null) {
            MAVEN_HOME.set(mavenExecutable().resolve("../..").normalize());
        }
        return MAVEN_HOME.get();
    }

    /**
     * Returns the version of the {@code mvn} executable found via {@link MavenInvocation#mavenExecutable()}.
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
            final String fileName = libDir.relativize(jarFile).toString();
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
        requireNonNull(jarFilePath);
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
     * Check that the installed Maven version is at least the given minimum.
     *
     * @param requiredMinimumVersion required minimum version
     * @throws IllegalStateException if the installed version does not meet the requirement
     */
    public static void requireMavenVersion(MavenVersion requiredMinimumVersion) {
        requireNonNull(requiredMinimumVersion);
        // This catches if we can find the mvn executable or not. We want to
        // catch this error independently of getting the maven version (since
        // getting the maven version is fragile).
        Path executable = mavenExecutable();
        LOGGER.debug("Found maven executable " + executable);

        MavenVersion installed;
        try {
            installed = installedVersion();
        } catch (Exception ex) {
            // Could not determine the Maven version. The code to do so is fragile and is known
            // not to work in some environments (especially where shims are involved). So
            // don't fail if we can't determine the maven version.
            LOGGER.debug("Could not determine Maven version: " + ex
                    + " Assuming version is acceptable.");
            return;
        }
        // If we were able to determine the maven version, go ahead and make sure it is acceptable.
        if (!installed.isGreaterThanOrEqualTo(requiredMinimumVersion)) {
            throw new AnsiException(VERSION_ERROR,
                                    installed.toString(),
                                    requiredMinimumVersion.toString(),
                                    MAVEN_DOWNLOAD_URL);
        }
    }

    /**
     * Add an optional Maven argument. A null value leaves the command line unchanged.
     *
     * @param value argument or {@code null}
     * @return this invocation
     */
    public MavenInvocation optionalArg(String value) {
        if (value != null) {
            args(value);
        }
        return this;
    }

    /**
     * Set the debug port for the Maven JVM. Zero disables debugging.
     *
     * @param value debug port
     * @return this invocation
     */
    public MavenInvocation debugPort(int value) {
        debugPort = value;
        return this;
    }

    /**
     * Select a Maven executable explicitly.
     *
     * @param value Maven executable
     * @return this invocation
     */
    public MavenInvocation executable(Path value) {
        executable = requireNonNull(value);
        return this;
    }

    @Override
    protected MavenInvocation self() {
        return this;
    }

    @Override
    protected List<String> prepare(Map<String, String> environment) {
        requireNonNull(directory(), "directory required");
        Path selected;
        if (executable == null) {
            requireMavenVersion(DEFAULT_MINIMUM);
            selected = mavenExecutable();
        } else {
            selected = executable;
        }
        requireJavaExecutable();

        boolean ansi = AnsiState.enabled();
        List<String> ansiArguments = List.of("-D" + AnsiState.PROPERTY + "=" + ansi, "-Djansi.force=" + ansi);
        Logger.Level level = LOGGER.level();
        List<String> command = new ArrayList<>();
        command.add(selected.toString());
        command.addAll(arguments());
        if (level == Logger.Level.DEBUG) {
            command.add("--debug");
        }
        command.add("-D" + Logger.LEVEL_PROPERTY + "=" + level.name());
        command.addAll(ansiArguments);
        if (DebugPorts.CHILD > 0) {
            command.add("-D" + CHILD_DEBUG_PORT_PROPERTY + "=" + DebugPorts.CHILD);
        }
        if (!ansi) {
            command.add("--batch-mode");
        }

        environment.computeIfAbsent(JAVA_HOME_VAR, key -> javaHome());
        prependPath(environment, findMavenExecutable().orElse(selected.toAbsolutePath()).getParent());
        environment.computeIfPresent(MAVEN_DEBUG_OPTS_VAR, (key, value) -> "");

        String mavenOpts = removeDebugOption(environment.get(MAVEN_OPTS_VAR));
        if (debugPort > 0) {
            mavenOpts = addMavenOption(DEBUG_OPT_PREFIX + debugPort, mavenOpts);
        }
        // Maven checks ANSI configuration before processing command-line properties
        mavenOpts = addMavenOption("-D" + HELIDON_CHILD_PROCESS_PROPERTY + "=true", mavenOpts);
        environment.put(MAVEN_OPTS_VAR, addMavenOption(String.join(" ", ansiArguments), mavenOpts));
        return command;
    }

    private static Optional<Path> findMavenExecutable() {
        Path cached = MAVEN_EXECUTABLE.get();
        if (cached != null) {
            return Optional.of(cached);
        }
        Path maven = findExecutableInPath(MAVEN_BINARY_NAME)
                .or(() -> Optional.ofNullable(toMavenExecutable(MAVEN_HOME_VAR)))
                .or(() -> Optional.ofNullable(toMavenExecutable(MVN_HOME_VAR)))
                .orElse(null);
        if (maven == null) {
            return Optional.empty();
        }
        try {
            maven = maven.toRealPath();
            Path shimmed = maven.resolve("../..").normalize().resolve(MAVEN_SHIM_TARGET);
            if (Files.exists(shimmed)) {
                maven = shimmed.toRealPath();
            }
            MAVEN_EXECUTABLE.set(maven);
            return Optional.of(maven);
        } catch (IOException ex) {
            throw new IllegalStateException(ex.getMessage(), ex);
        }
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

    private static String addMavenOption(String option, String mavenOpts) {
        return mavenOpts == null ? option : mavenOpts.trim() + " " + option;
    }

    private static String removeDebugOption(String mavenOpts) {
        if (mavenOpts != null && mavenOpts.contains(DEBUG_OPT_PREFIX)) {
            return Arrays.stream(mavenOpts.trim().split(" "))
                         .filter(opt -> !opt.startsWith(DEBUG_OPT_PREFIX))
                         .collect(Collectors.joining(" "));
        }
        return mavenOpts;
    }

    // Resolve these properties when the first invocation is created
    private static final class DebugPorts {
        private static final int DEFAULT = Integer.getInteger(DEBUG_PORT_PROPERTY, 0);
        private static final int CHILD = Integer.getInteger(CHILD_DEBUG_PORT_PROPERTY, 0);
    }
}
