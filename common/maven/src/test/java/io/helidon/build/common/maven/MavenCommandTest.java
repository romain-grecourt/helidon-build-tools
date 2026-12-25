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

import java.nio.file.Path;

import io.helidon.build.common.ansi.AnsiException;
import io.helidon.build.common.ansi.AnsiState;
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
class MavenCommandTest {

    @TempDir
    private Path directory;

    @Test
    void testMavenVersionFailureRendersMarkup() {
        try {
            MavenCommand.installedVersion();
        } catch (RuntimeException e) {
            assumeTrue(false, "Installed Maven version could not be determined");
        }

        AnsiState.disable();
        var minimum = MavenVersion.toMavenVersion("9999.0.0");
        var failure = assertThrows(AnsiException.class, () -> MavenCommand.requireMavenVersion(minimum));
        assertThat(failure.getMessage(), containsString("Version 9999.0.0 or later is required."));
        assertThat(failure.getMessage(), not(containsString("$(")));
    }

    @Test
    void testForwardsLoggerLevel(LoggerRecorder logger) {
        var property = System.getProperty(Logger.LEVEL_PROPERTY);
        var builder = MavenCommand.builder().directory(directory)
                .addArgument("-Dlog.level=ERROR");
        logger.level(Level.DEBUG);
        var debugCommand = builder.build().command();
        assertThat(debugCommand, hasItem("-Dlog.level=DEBUG"));
        assertThat(debugCommand, hasItem("--debug"));
        logger.level(Level.VERBOSE);
        var verboseCommand = builder.build().command();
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
        var command = MavenCommand.builder()
                .directory(directory)
                .addArgument("-Dio.helidon.build.ansi=true")
                .addArgument("-Djansi.force=true")
                .build()
                .command();
        assertThat(command.indexOf("-Dio.helidon.build.ansi=false"),
                   greaterThan(command.indexOf("-Dio.helidon.build.ansi=true")));
        assertThat(command.indexOf("-Djansi.force=false"), greaterThan(command.indexOf("-Djansi.force=true")));
        assertThat(System.getProperty(AnsiState.PROPERTY), is(ansi));
        assertThat(System.getProperty("jansi.force"), is(force));
    }
}
