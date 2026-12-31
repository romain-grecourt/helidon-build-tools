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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.helidon.build.cli.harness.CommandFailedException;
import io.helidon.build.common.Ambient;
import io.helidon.build.common.SubstitutionVariables;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiException;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;
import io.helidon.build.common.test.utils.AmbientExtension;
import io.helidon.build.common.test.utils.WorkDirExtension;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junitpioneer.jupiter.RestoreSystemProperties;

import static java.nio.charset.StandardCharsets.UTF_8;
import static io.helidon.build.common.FileUtils.cwd;
import static io.helidon.build.common.FileUtils.directory;
import static io.helidon.build.common.FileUtils.ensureDirectory;
import static io.helidon.build.common.FileUtils.zip;
import static io.helidon.build.common.ansi.AnsiEscapes.strip;
import static io.helidon.build.common.test.utils.LogMatchers.matches;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Unit test for embedded mode.
 */
@ExtendWith({WorkDirExtension.class, AmbientExtension.class})
@RestoreSystemProperties
class EmbeddedModeTest {

    private final Path workDir;
    private final ConsoleRecorder console;
    private String metadataUrl;
    private Path projectDir;

    EmbeddedModeTest(Path workDir, ConsoleRecorder console) {
        this.workDir = workDir;
        this.console = console;
    }

    @BeforeAll
    static void plainOutput() {
        AnsiState.disable();
    }

    @BeforeEach
    void setUp(LoggerRecorder logger, AmbientExtension.Bindings bindings) {
        logger.level(Level.INFO);
        projectDir = ensureDirectory(workDir.resolve("project"));
        bindings.add(UserConfig.create(workDir));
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

        assertThat(cwd(), is(projectDir));
        assertThat(UserConfig.current().path(), is(configDir.resolve("config")));
        assertThat(UserConfig.current().cacheDir(), is(configDir.resolve("cache")));
        assertThat(Metadata.builder().build().rootDir(), is(configDir.resolve("cache")));
        assertThat(new CommonOptions(null, null, null, false, null).project(), is(projectDir));
    }

    @Test
    void testValidCommand() {
        AnsiState.enable();
        Helidon.execute("version", "--url", metadataUrl);
        assertThat(Ansi.isStyled(console.stdOut()), is(true));

        var variables = SubstitutionVariables.of(Map.of(
                "buildVersion", BuildProperties.buildVersion(),
                "buildRevision", BuildProperties.buildRevision()));

        var output = strip(console.stdOut());
        assertThat(output, matches(variables.resolve("""
                ~...
                build.version            ${buildVersion}
                build.revision           ${buildRevision}
                ~...
                """)));
    }

    @Test
    void testUnknownCommand() {
        AnsiState.enable();
        var e = assertThrows(CommandFailedException.class, () -> Helidon.execute("foo"));
        assertThat(Ansi.isStyled(e.getMessage()), is(false));

        assertThat(e.getMessage(), matches("""
                'foo' is not a valid command.
                See 'helidon --help' for more information
                """.stripTrailing()));

        assertThat(console.stdErr(), is(""));
    }

    @Test
    void testInvalidCommand() {
        AnsiState.enable();
        var e = assertThrows(CommandFailedException.class, () -> Helidon.execute("*"));
        assertThat(Ansi.isStyled(e.getMessage()), is(false));

        assertThat(e.getMessage(), is("Invalid command name: *"));

        assertThat(console.stdErr(), is(""));
    }

    @Test
    void testHelpAndUsageWriteWholeReports() {
        assertThat(execute("help"), contains(allOf(
                containsString("Options"), containsString("Commands"), containsString("Run helidon COMMAND --help"))));
        AnsiState.enable();
        assertThat(execute("help", "init"), contains(allOf(
                containsString("Generate a new project"), containsString("--project \033[3mPATH\033[m"))));
    }

    @Test
    void testFormatStringInProperties() {
        System.setProperty("format", "%s");
        System.setProperty("format.backslash", "\\");
        System.setProperty("format.markup", "$(red value)");
        var reports = execute("info", "--verbose", "--url", metadataUrl)
                .stream()
                .filter(write -> write.contains("| General"))
                .toList();

        assertThat(reports, contains(containsString("| Environment Variables")));
        var output = reports.get(0);
        assertThat(values(output, "config.file"), contains(workDir.resolve(".helidon/config").toString()));
        assertThat(values(output, "cache.dir"), contains(workDir.resolve(".helidon/cache").toString()));
        assertThat(values(output, "format"), contains("%s"));
        assertThat(values(output, "format.backslash"), contains("\\"));
        assertThat(values(output, "format.markup"), contains("$(red value)"));
        assertThat(values(output, "user.dir"), contains(projectDir.toString()));
        assertThat(values(output, "user.home"), contains(System.getProperty("user.home")));
        assertThat(values(output, "formatEnv"), contains("%s"));
    }

    @Test
    void testUpdateNoticeWritesWholeReport() throws IOException {
        Files.write(workDir.resolve("cli-data/4.0.0/cli-data.zip"), zip(Map.of("metadata.properties", """
                cli.version=9999.0.0
                cli.9999.0.0.message=Latest note
                cli.9000.1.message=100% $(red literal)
                """)));
        var reports = execute("version", "--since", "1.0.0", "--url", metadataUrl)
                .stream()
                .filter(write -> write.contains("Version 9999.0.0 of this CLI is now available:"))
                .toList();

        assertThat(reports, contains(allOf(
                containsString("    9999.0.0  Latest note"),
                containsString("    9000.1    100% $(red literal)"),
                containsString("Please see "))));
    }

    @Test
    void testSystemPropertiesAreScopedToExecution() throws IOException {
        Path configFile = UserConfig.current().path();
        Files.writeString(configFile, "system_embedded.scope=configured\n");
        System.setProperty("embedded.scope", "original");

        Ambient.runWith(Ambient.of(UserConfig.create(workDir)), () -> {
            Helidon.execute("info", "--verbose", "--url", metadataUrl);
            assertThat(values(console.stdOut(), "embedded.scope"), contains("configured"));
            assertThat(System.getProperty("embedded.scope"), is("original"));

            assertThrows(CommandFailedException.class, () -> Helidon.execute("*"));
            assertThat(System.getProperty("embedded.scope"), is("original"));
        });
    }

    @Test
    void testPlainVersionOutput() {
        Helidon.execute("version", "--url", metadataUrl);
        var output = console.stdOut();
        assertThat(Ansi.isStyled(output), is(false));
        assertThat(output, containsString("build.version"));
    }

    @Test
    void testPlainFlag() {
        AnsiState.enable();
        Helidon.execute("version", "--plain", "--url", metadataUrl);
        var output = console.stdOut();
        assertThat(Ansi.isStyled(output), is(false));
        assertThat(output, containsString("build.version"));
    }

    @Test
    void testStyledErrorMessage() {
        AnsiState.enable();
        assertVersionError(true);
    }

    @Test
    void testPlainErrorMessage() {
        assertVersionError(false);
    }

    private void assertVersionError(boolean ansi) {
        var e = assertThrows(CommandFailedException.class,
                             () -> Helidon.execute("init", "--version", "99.99", "--url", metadataUrl));

        assertThat(e.getMessage(), is("Helidon version 99.99 not found."));
        assertThat(e.getCause(), instanceOf(AnsiException.class));
        assertThat(Ansi.isStyled(e.getCause().getMessage()), is(ansi));
        assertThat(strip(e.getCause().getMessage()), is(e.getMessage()));
        assertThat(strip(console.stdOut()), not(containsString("Helidon version 99.99 not found.")));
        assertThat(console.stdErr(), is(""));
    }

    private static List<String> execute(String... args) {
        var writes = new ArrayList<String>();
        Console.runWith(Console.builder()
                .output(Console.Output.create(new OutputStream() {
                    @Override
                    public void write(int value) {
                        write(new byte[] {(byte) value}, 0, 1);
                    }

                    @Override
                    public void write(byte[] bytes, int offset, int length) {
                        writes.add(new String(bytes, offset, length, UTF_8));
                    }
                }))
                .build(), () -> Helidon.execute(args));
        return writes;
    }

    private static List<String> values(String output, String key) {
        return output.lines()
                .filter(line -> line.startsWith(key + " "))
                .map(line -> line.substring(key.length()).trim())
                .distinct()
                .toList();
    }
}
