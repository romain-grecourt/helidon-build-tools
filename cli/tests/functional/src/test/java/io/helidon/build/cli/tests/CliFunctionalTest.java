/*
 * Copyright (c) 2022, 2026 Oracle and/or its affiliates.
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

package io.helidon.build.cli.tests;

import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import io.helidon.build.cli.common.ArchetypesData;
import io.helidon.build.cli.impl.Helidon;
import io.helidon.build.cli.impl.UserConfig;
import io.helidon.build.cli.tests.ProcessInvocation.Monitor;
import io.helidon.build.cli.tests.ProcessInvocation.MonitorException;
import io.helidon.build.common.LazyValue;
import io.helidon.build.common.SourcePath;
import io.helidon.build.common.Strings;
import io.helidon.build.common.logging.LogLevel;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import static io.helidon.build.cli.tests.FunctionalUtils.CLI_BIN_DIR;
import static io.helidon.build.cli.tests.FunctionalUtils.CLI_DATA_URL;
import static io.helidon.build.cli.tests.FunctionalUtils.CLI_DIR;
import static io.helidon.build.cli.tests.FunctionalUtils.CLI_DIRNAME;
import static io.helidon.build.cli.tests.FunctionalUtils.CLI_EXE;
import static io.helidon.build.cli.tests.FunctionalUtils.CLI_VERSION;
import static io.helidon.build.cli.tests.FunctionalUtils.MAVEN_LOCAL_REPO;
import static io.helidon.build.common.FileUtils.list;
import static io.helidon.build.common.FileUtils.location;
import static io.helidon.build.common.FileUtils.unique;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.both;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.fail;

class CliFunctionalTest {

    private static final Path CWD = location(CliFunctionalTest.class).resolve("../cli-functional-test").normalize();
    private static final LazyValue<Path> INPUT_FILE = new LazyValue<>(CliFunctionalTest::inputFile);
    private static final String CYGWIN_BASH = System.getenv().getOrDefault("CYGWIN_BASH", "");

    static {
        LogLevel.set(LogLevel.DEBUG);
    }

    @BeforeAll
    static void setup() {
        System.setProperty("io.helidon.build.common.maven.url.localRepo", MAVEN_LOCAL_REPO.get());
    }

    @Test
    void testCliContent() {
        List<String> content = list(CLI_DIR.get(), 4).stream()
                .peek(p -> assertThat(Files.exists(p), is(true)))
                .map(CLI_DIR.get()::relativize)
                .map(Path::toString)
                .map(Strings::normalizePath)
                .collect(Collectors.toList());

        // ensure the main directories are present
        assertThat(content, hasItems(CLI_DIRNAME + "/bin"));
        assertThat(content, hasItems(CLI_DIRNAME + "/libs"));

        // ensure the main files are present
        assertThat(content, hasItems(CLI_DIRNAME + "/bin/helidon"));
        assertThat(content, hasItems(CLI_DIRNAME + "/bin/helidon.bat"));
        assertThat(content, hasItems(CLI_DIRNAME + "/helidon-cli.jar"));
        assertThat(content, hasItems(CLI_DIRNAME + "/LICENSE.txt"));
        assertThat(content.stream().anyMatch(path -> path.contains("helidon-cli-plugin-")), is(false));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("initLaunchers")
    void testBatch(Launcher launcher) {
        Path cwd = unique(CWD, "batch");
        try (Monitor monitor = new CliInvocation(initLauncher(launcher, cwd))
                .cwd(cwd)
                .args("init",
                        "--batch",
                        "--reset",
                        "--url", CLI_DATA_URL.get(),
                        "--project", "my project",
                        "--groupId", "com.acme",
                        "--artifactId", "batch-test",
                        "--package", "com.acme",
                        "--version", CLI_VERSION.get())
                .start()) {

            monitor.await();
            Path projectDir = monitor.cwd().resolve("my project");
            String expectedOutput = String.format("Switch directory to %s to use CLI", projectDir);
            assertThat(monitor.output(), containsString(expectedOutput));
            validateProject(projectDir);
        }
    }

    @Test
    void testBatchEmbedded() {
        Path projectDir = unique(CWD, "batch-embedded");
        Helidon.execute(
                "init",
                "--batch",
                "--reset",
                "--url", CLI_DATA_URL.get(),
                "--project", projectDir.toString(),
                "--groupId", "com.acme",
                "--artifactId", "batch-embedded",
                "--package", "com.acme",
                "--version", CLI_VERSION.get());

        validateProject(projectDir);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("initLaunchers")
    void testInteractive(Launcher launcher) {
        Path cwd = unique(CWD, "interactive");
        try (Monitor monitor = new CliInvocation(initLauncher(launcher, cwd))
                .inputFile(INPUT_FILE.get())
                .cwd(cwd)
                .args("init",
                        "--plain",
                        "--reset",
                        "--url", CLI_DATA_URL.get(),
                        "--project", "my-project")
                .start()) {

            monitor.await();
            Path projectDir = monitor.cwd().resolve("my-project");
            String expectedOutput = String.format("Switch directory to %s to use CLI", projectDir);
            assertThat(monitor.output(), containsString(expectedOutput));
            validateProject(projectDir);
        }
    }

    @Test
    void testDebug() {
        try (Monitor monitor = new CliInvocation()
                .bin(CLI_EXE.get())
                .cwd(unique(CWD, "debug"))
                .args("init",
                        "--batch",
                        "--debug",
                        "--reset",
                        "--url", CLI_DATA_URL.get(),
                        "--project", "my-project",
                        "--groupId", "com.acme",
                        "--artifactId", "debug",
                        "--package", "com.acme",
                        "--version", CLI_VERSION.get())
                .start()) {

            monitor.await();
            assertThat(monitor.output(), containsString("Found maven executable"));
            validateProject(monitor.cwd().resolve("my-project"));
        }
    }

    @Test
    void testVerbose() {
        try (Monitor monitor = new CliInvocation()
                .bin(CLI_EXE.get())
                .cwd(CWD)
                .args("--verbose", "info")
                .start()) {

            monitor.await();
            String output = monitor.output();
            assertThat(output, containsString("java.class.path"));
            assertThat(output, containsString("build.date"));
            assertThat(output, containsString("java.vm.name"));
            assertThat(output, not(containsString("plugin.build.")));
        }
    }

    @Test
    void incorrectFlavorTest() {
        try (Monitor monitor = new CliInvocation()
                .bin(CLI_EXE.get())
                .cwd(CWD)
                .args("init",
                        "--flavor", "wrongFlavor",
                        "--version", CLI_VERSION.get())
                .start()) {

            monitor.await();
            fail("Exception should have been thrown due to wrong flavor input.");
        } catch (MonitorException ex) {
            assertThat(ex.output(), containsString("Invalid choice: wrongFlavor"));
        }
    }

    @Test
    void incorrectHelidonVersionTest() {
        try (Monitor monitor = new CliInvocation()
                .bin(CLI_EXE.get())
                .cwd(CWD)
                .args("init",
                        "--version", "0.0.0")
                .start()) {

            monitor.await();
            fail("Exception should have been thrown because of wrong helidon version.");
        } catch (MonitorException ex) {
            assertThat(ex.output(), containsString("Helidon version 0.0.0 not found."));
        }
    }

    @Test
    void testVersionCommand() {
        try (Monitor monitor = new CliInvocation()
                .bin(CLI_EXE.get())
                .cwd(CWD)
                .args("version")
                .start()) {

            monitor.await();
            String output = monitor.output();
            assertThat(output, containsString(CLI_VERSION.get()));
            assertThat(output, containsString("default.helidon.version"));
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CLI_JAVA_HOME", matches = ".*\\S.*")
    void testHelpWithConfiguredJava() {
        try (Monitor monitor = cliWithConfiguredJava()
                .cwd(CWD)
                .args("--plain", "help")
                .start()) {

            monitor.await();
            assertThat(monitor.output(), containsString("Usage: helidon"));
        }
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "CLI_JAVA_HOME", matches = ".*\\S.*")
    void testVersionWithConfiguredJava() {
        try (Monitor monitor = cliWithConfiguredJava()
                .cwd(CWD)
                .args("--plain", "version", "--reset", "--url", CLI_DATA_URL.get())
                .start()) {

            monitor.await();
            String output = monitor.output();
            assertThat(output.lines().collect(Collectors.toList()),
                       hasItem(both(startsWith("default.helidon.version ")).and(endsWith(" " + CLI_VERSION.get()))));
        }
    }

    @Test
    void testCacheContent() {
        try (Monitor monitor = new CliInvocation()
                .bin(CLI_EXE.get())
                .cwd(CWD)
                .args("info",
                        "--reset",
                        "--url", CLI_DATA_URL.get())
                .start()) {

            monitor.await();
            Path cacheDir = UserConfig.current().cacheDir();
            List<String> content = SourcePath.scan(cacheDir).stream()
                    .map(SourcePath::asString)
                    .collect(Collectors.toList());
            ArchetypesData data = ArchetypesData.load(cacheDir.resolve("versions.xml"));
            String defaultVersion = data.defaultVersion().toString();

            assertThat(content, hasItem("/versions.xml"));
            assertThat(content, hasItem("/" + defaultVersion + "/.lastUpdate"));
        }
    }

    private static Stream<Launcher> initLaunchers() {
        return CYGWIN_BASH.isBlank() ? Stream.of(Launcher.DEFAULT) : Stream.of(Launcher.DEFAULT, Launcher.CYGWIN);
    }

    private static ProcessBuilder initLauncher(Launcher launcher, Path cwd) {
        if (launcher == Launcher.DEFAULT) {
            return new ProcessBuilder(CLI_EXE.get().toString());
        }

        Path bash = Path.of(CYGWIN_BASH).toAbsolutePath();
        Path script = cwd.relativize(CLI_BIN_DIR.get().resolve("helidon"));
        ProcessBuilder processBuilder = new ProcessBuilder(bash.toString(), Strings.normalizePath(script));
        var environment = processBuilder.environment();
        String pathKey = environment.keySet().stream().filter("PATH"::equalsIgnoreCase).findFirst().orElse("PATH");
        environment.merge(pathKey, bash.getParent().toString(), (path, prefix) -> prefix + File.pathSeparator + path);
        return processBuilder;
    }

    private static CliInvocation cliWithConfiguredJava() {
        ProcessBuilder processBuilder = new ProcessBuilder(CLI_EXE.get().toString());
        processBuilder.environment().put("JAVA_HOME", System.getenv("CLI_JAVA_HOME"));
        return new CliInvocation(processBuilder);
    }

    static void validateProject(Path dir) {
        List<SourcePath> files = SourcePath.scan(dir);
        assertThat(files.stream().anyMatch(path -> path.matches("pom.xml")), is(true));
        assertThat(files.stream().anyMatch(path -> path.matches(".helidon")), is(true));
        assertThat(files.stream().anyMatch(path -> path.matches("**/*.java")), is(true));
    }

    static Path inputFile() {
        try {
            return Files.writeString(unique(CWD, "input.txt"), "\n\n\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private enum Launcher {
        DEFAULT,
        CYGWIN
    }
}
