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

package io.helidon.build.devloop.maven;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import io.helidon.build.cli.common.ProjectConfig;
import io.helidon.build.common.FileUtils;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.test.utils.ConfigurationParameterSource;
import io.helidon.build.common.test.utils.JUnitLauncher;
import io.helidon.build.devloop.TestMonitor;

import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;

import static io.helidon.build.cli.common.CliProperties.ENABLE_HELIDON_CLI;
import static io.helidon.build.cli.common.ProjectConfig.DOT_HELIDON;
import static io.helidon.build.cli.common.ProjectConfig.PROJECT_LAST_BUILD_SUCCESS_TIME;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.notNullValue;

/**
 * Tests {@link MavenProjectConfigCollector}.
 */
@Order(2)
@EnabledIfSystemProperty(named = JUnitLauncher.IDENTITY_PROP, matches = "true")
@SuppressWarnings("SpellCheckingInspection")
class MavenProjectConfigCollectorTestIT {
    private static final String DEBUG_ARG = "-Dproject.config.collector.debug=true";

    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testDisabledDoesNothing(String basedir) throws Exception {
        final var projectDir = Path.of(basedir);
        final var executor = new ForkedMavenExecutor(projectDir, new TestMonitor(1), 120);
        final var dotHelidonFile = projectDir.resolve(DOT_HELIDON);

        Files.deleteIfExists(dotHelidonFile);

        final var output = ConsoleRecorder.create(Console.current());
        Console.runWith(output, () -> executor.execute(DEBUG_ARG, "validate"));
        assertThat(output.output(), not(containsString(DOT_HELIDON + " file is missing")));
    }

    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testMissingDotHelidonFileDoesNotCauseFailure(String basedir) throws Exception {
        final var projectDir = Path.of(basedir);
        final var executor = new ForkedMavenExecutor(projectDir, new TestMonitor(1), 120);
        final var dotHelidonFile = projectDir.resolve(DOT_HELIDON);

        Files.deleteIfExists(dotHelidonFile);

        final var output = ConsoleRecorder.create(Console.current());
        Console.runWith(output, () -> executor.execute(DEBUG_ARG, ENABLE_HELIDON_CLI, "validate"));
        assertThat(output.output(), containsString(DOT_HELIDON + " file is missing"));
    }

    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testWithoutCompile(String basedir) throws Exception {
        final var projectDir = Path.of(basedir);
        final var executor = new ForkedMavenExecutor(projectDir, new TestMonitor(1), 120);
        final var dotHelidonFile = projectDir.resolve(DOT_HELIDON);

        Files.deleteIfExists(dotHelidonFile);
        FileUtils.touch(dotHelidonFile);
        var config = ProjectConfig.projectConfig(projectDir);
        assertThat(config.keySet(), is(Set.of("schema.version")));

        final var output = ConsoleRecorder.create(Console.current());
        Console.runWith(output, () -> executor.execute(DEBUG_ARG, ENABLE_HELIDON_CLI, "validate"));
        assertThat(output.output(), containsString("Helidon project is supported"));
        assertThat(output.output(), not(containsString("Updating config")));

        config = ProjectConfig.projectConfig(projectDir);
        assertThat(config.keySet(), is(Set.of("schema.version")));
    }

    @ParameterizedTest
    @ConfigurationParameterSource("basedir")
    void testWithCompile(String basedir) throws Exception {
        final var projectDir = Path.of(basedir);
        final var executor = new ForkedMavenExecutor(projectDir, new TestMonitor(1), 120);
        final var dotHelidonFile = projectDir.resolve(DOT_HELIDON);

        Files.deleteIfExists(dotHelidonFile);
        FileUtils.touch(dotHelidonFile);
        var config = ProjectConfig.projectConfig(projectDir);
        assertThat(config.keySet(), is(Set.of("schema.version")));

        final var output = ConsoleRecorder.create(Console.current());
        final var startTime = System.currentTimeMillis();
        Console.runWith(output, () -> executor.execute(DEBUG_ARG, ENABLE_HELIDON_CLI, "compile"));
        assertThat(output.output(), containsString("Helidon project is supported"));
        assertThat(output.output(), containsString("Updating config"));

        config = ProjectConfig.projectConfig(projectDir);
        assertThat(config.keySet().size(), is(greaterThan(1)));
        assertThat(config.property(PROJECT_LAST_BUILD_SUCCESS_TIME), is(notNullValue()));
        assertThat(config.lastSuccessfulBuildTime(), is(greaterThan(startTime)));
    }
}
