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
package io.helidon.build.cli.impl;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import io.helidon.build.common.SubstitutionVariables;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.test.utils.WorkDirExtension;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junitpioneer.jupiter.RestoreSystemProperties;

import static io.helidon.build.common.FileUtils.cwd;
import static io.helidon.build.common.FileUtils.directory;
import static io.helidon.build.common.FileUtils.ensureDirectory;
import static io.helidon.build.common.FileUtils.userHome;
import static io.helidon.build.common.FileUtils.zip;
import static io.helidon.build.common.ansi.AnsiEscapes.strip;
import static io.helidon.build.common.test.utils.LogMatchers.matches;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit test for embedded mode.
 */
@ExtendWith(WorkDirExtension.class)
@RestoreSystemProperties
class EmbeddedModeTest {

    private final Path workDir;
    private String metadataUrl;
    private Path projectDir;

    EmbeddedModeTest(Path workDir) {
        this.workDir = workDir;
    }

    @BeforeEach
    void setUp() {
        System.setProperty("user.home", workDir.toString());
        projectDir = ensureDirectory(workDir.resolve("project"));
        System.setProperty("user.dir", projectDir.toString());
        metadataUrl = directory(workDir.resolve("cli-data"), Map.of(
                "versions.xml", """
                        <data>
                            <archetypes>
                                <version default="true">4.0.0</version>
                            </archetypes>
                        </data>
                        """,
                "4.0.0/cli-data.zip", zip(Map.of(
                        "metadata.properties", "cli.version=0.0.1\n"))))
                .toUri()
                .toString();
    }

    @Test
    void testRedirectedPaths() {
        Path configDir = workDir.resolve(".helidon");

        assertThat(userHome(), is(workDir));
        assertThat(cwd(), is(projectDir));
        assertThat(UserConfig.current().path(), is(configDir.resolve("config")));
        assertThat(UserConfig.current().cacheDir(), is(configDir.resolve("cache")));
        assertThat(Metadata.builder().build().rootDir(), is(configDir.resolve("cache")));
        assertThat(new CommonOptions(null, null, null, false, null).project(), is(projectDir));
    }

    @Test
    void testValidCommand() {
        var recorder = execute(true, "version", "--url", metadataUrl);
        assertThat(Ansi.isStyled(recorder.stdOut()), is(true));

        var variables = SubstitutionVariables.of(Map.of(
                "buildVersion", BuildProperties.buildVersion(),
                "buildRevision", BuildProperties.buildRevision()));

        var output = strip(recorder.stdOut());
        assertThat(output, matches(variables.resolve("""
                ~...
                build.version            ${buildVersion}
                build.revision           ${buildRevision}
                ~...
                """)));
    }

    @Test
    void testUnknownCommand() {
        var recorder = recorder(true);
        var e = assertThrows(Error.class, () -> execute(recorder, "foo"));
        assertThat(Ansi.isStyled(e.getMessage()), is(false));

        assertThat(e.getMessage(), matches("""
                'foo' is not a valid command.
                See 'helidon --help' for more information
                """.stripTrailing()));

        assertThat(Ansi.isStyled(recorder.stdErr()), is(true));
        assertThat(strip(recorder.stdErr()).stripTrailing(), matches("""
                error: 'foo' is not a valid command.
                See 'helidon --help' for more information
                """.stripTrailing()));
    }

    @Test
    void testInvalidCommand() {
        var recorder = recorder(true);
        var e = assertThrows(Error.class, () -> execute(recorder, "*"));
        assertThat(Ansi.isStyled(e.getMessage()), is(false));

        assertThat(e.getMessage(), is("Invalid command name: *"));

        assertThat(Ansi.isStyled(recorder.stdErr()), is(true));
        assertThat(strip(recorder.stdErr()), is("error: Invalid command name: *" + System.lineSeparator()));
    }

    @Test
    void testFormatStringInProperties() {
        System.setProperty("format", "%s");
        var recorder = execute(false, "info", "--verbose", "--url", metadataUrl);

        var output = strip(recorder.stdOut());
        assertThat(values(output, "config.file"), contains(workDir.resolve(".helidon/config").toString()));
        assertThat(values(output, "cache.dir"), contains(workDir.resolve(".helidon/cache").toString()));
        assertThat(values(output, "format"), contains("%s"));
        assertThat(values(output, "user.dir"), contains(projectDir.toString()));
        assertThat(values(output, "user.home"), contains(workDir.toString()));
        assertThat(values(output, "formatEnv"), contains("%s"));
    }

    @Test
    void testSystemPropertiesAreScopedToExecution() throws IOException {
        Path configFile = ensureDirectory(workDir.resolve(".helidon")).resolve("config");
        Files.writeString(configFile, "system_embedded.scope=configured\n");
        System.setProperty("embedded.scope", "original");

        var recorder = execute(false, "info", "--verbose", "--url", metadataUrl);

        var output = strip(recorder.stdOut());
        assertThat(values(output, "embedded.scope"), contains("configured"));
        assertThat(System.getProperty("embedded.scope"), is("original"));

        assertThrows(Error.class, () -> Helidon.execute("*"));
        assertThat(System.getProperty("embedded.scope"), is("original"));
    }

    @Test
    void testPlainVersionOutput() {
        var output = execute(false, "version", "--url", metadataUrl).stdOut();
        assertThat(Ansi.isStyled(output), is(false));
        assertThat(output, containsString("build.version"));
    }

    @Test
    void testPlainFlag() {
        var output = execute(true, "version", "--plain", "--url", metadataUrl).stdOut();
        assertThat(Ansi.isStyled(output), is(false));
        assertThat(output, containsString("build.version"));
    }

    @Test
    void testStyledErrorOutput() {
        assertVersionError(true);
    }

    @Test
    void testPlainErrorOutput() {
        assertVersionError(false);
    }

    @AfterEach
    void restoreAnsiPolicy() {
        AnsiState.reset();
    }

    private void assertVersionError(boolean ansi) {
        var output = recorder(ansi);
        var e = assertThrows(Error.class,
                () -> execute(output, "init", "--version", "99.99", "--url", metadataUrl));

        assertThat(e.getMessage(), is("Helidon version 99.99 not found."));
        assertThat(Ansi.isStyled(output.stdOut()), is(ansi));
        assertThat(strip(output.stdOut()), containsString("Helidon version 99.99 not found."));
    }

    private static ConsoleRecorder execute(boolean ansi, String... args) {
        var output = recorder(ansi);
        execute(output, args);
        return output;
    }

    private static void execute(ConsoleRecorder output, String... args) {
        Console.runWith(output, () -> Helidon.execute(args));
    }

    private static ConsoleRecorder recorder(boolean ansi) {
        if (ansi) {
            AnsiState.enable();
        } else {
            AnsiState.disable();
        }
        return ConsoleRecorder.create(Console.builder()
                .output(Console.Output.create(OutputStream.nullOutputStream(), Ansi.global()))
                .error(Console.Output.create(OutputStream.nullOutputStream(), Ansi.global()))
                .build());
    }

    private static List<String> values(String output, String key) {
        return output.lines()
                .filter(line -> line.startsWith(key + " "))
                .map(line -> line.substring(key.length()).trim())
                .distinct()
                .toList();
    }
}
