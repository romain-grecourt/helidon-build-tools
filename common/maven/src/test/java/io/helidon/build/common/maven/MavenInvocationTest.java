/*
 * Copyright (c) 2021, 2026 Oracle and/or its affiliates.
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

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;

import io.helidon.build.common.OSType;
import io.helidon.build.common.ansi.AnsiException;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;
import io.helidon.build.common.test.utils.AmbientExtension;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@ExtendWith(AmbientExtension.class)
class MavenInvocationTest {

    @TempDir
    private Path directory;

    @Test
    void testMavenVersionFailureRendersMarkup() {
        try {
            MavenInvocation.installedVersion();
        } catch (RuntimeException e) {
            assumeTrue(false, "Installed Maven version could not be determined");
        }

        AnsiState.disable();
        var minimum = MavenVersion.toMavenVersion("9999.0.0");
        var failure = assertThrows(AnsiException.class, () -> MavenInvocation.requireMavenVersion(minimum));
        assertThat(failure.getMessage(), containsString("Version 9999.0.0 or later is required."));
        assertThat(failure.getMessage(), not(containsString("$(")));
    }

    @Test
    void testForwardsLoggerLevel(LoggerRecorder logger) {
        var property = System.getProperty(Logger.LEVEL_PROPERTY);
        var invocation = MavenInvocation.create().directory(directory)
                .args("-Dlog.level=ERROR");
        logger.level(Level.DEBUG);
        var debugCommand = invocation.prepare(new HashMap<>(System.getenv()));
        assertThat(debugCommand, hasItem("-Dlog.level=DEBUG"));
        assertThat(debugCommand, hasItem("--debug"));
        logger.level(Level.VERBOSE);
        var verboseCommand = invocation.prepare(new HashMap<>(System.getenv()));
        assertThat(verboseCommand, hasItem("-Dlog.level=VERBOSE"));
        assertThat(verboseCommand, not(hasItem("--debug")));
        assertThat(verboseCommand.indexOf("-Dlog.level=VERBOSE"), greaterThan(verboseCommand.indexOf("-Dlog.level=ERROR")));
        assertThat(System.getProperty(Logger.LEVEL_PROPERTY), is(property));
    }

    @Test
    void testForwardsEffectiveAnsi() {
        var ansi = System.getProperty(AnsiState.PROPERTY);
        var force = System.getProperty("jansi.force");
        AnsiState.disable();
        var command = MavenInvocation.create()
                .directory(directory)
                .args("-Dio.helidon.build.ansi=true")
                .args("-Djansi.force=true")
                .prepare(new HashMap<>(System.getenv()));
        assertThat(command.indexOf("-Dio.helidon.build.ansi=false"),
                   greaterThan(command.indexOf("-Dio.helidon.build.ansi=true")));
        assertThat(command.indexOf("-Djansi.force=false"), greaterThan(command.indexOf("-Djansi.force=true")));
        assertThat(System.getProperty(AnsiState.PROPERTY), is(ansi));
        assertThat(System.getProperty("jansi.force"), is(force));
    }

    @Test
    void testPreparesMavenChildEnvironment() throws Exception {
        boolean windows = OSType.CURRENT_OS == OSType.Windows;
        Path executable = directory.resolve(windows ? "maven-env.cmd" : "maven-env");
        Files.writeString(executable, windows
                ? "@echo off\r\necho %MAVEN_OPTS%\r\necho %JAVA_HOME%\r\necho cleared=%MAVEN_DEBUG_OPTS%\r\n"
                : "#!/bin/sh\nprintf '%s\\n' \"$MAVEN_OPTS\" \"$JAVA_HOME\" \"cleared=$MAVEN_DEBUG_OPTS\"\n");
        if (!windows) {
            assertThat(executable.toFile().setExecutable(true), is(true));
        }

        AnsiState.disable();
        try (var monitor = MavenInvocation.create()
                .executable(executable)
                .directory(directory)
                .environment("JAVA_HOME", "selected-java-home")
                .environment("MAVEN_OPTS", "-Dkeep=true -agentlib:jdwp=transport=dt_socket,server=y,suspend=y,address=*:1")
                .environment("MAVEN_DEBUG_OPTS", "stale-debug-options")
                .debugPort(5009)
                .console(Console.quiet())
                .captureOutput()
                .start()) {
            monitor.await(Duration.ofSeconds(10));
            String output = monitor.stdOut();
            assertThat(output, containsString("-Dkeep=true"));
            assertThat(output, containsString("address=*:5009"));
            assertThat(output, not(containsString("address=*:1")));
            assertThat(output, containsString("-Dhelidon.child.process=true"));
            assertThat(output, containsString("-Djansi.force=false"));
            assertThat(output, containsString("selected-java-home"));
            assertThat(output, not(containsString("stale-debug-options")));
        }
    }
}
