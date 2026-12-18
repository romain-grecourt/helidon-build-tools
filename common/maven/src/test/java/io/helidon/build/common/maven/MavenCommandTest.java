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
import java.util.List;

import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;

class MavenCommandTest {

    private static final Logger LOGGER = Logger.global();

    @TempDir
    private Path directory;

    @Test
    void testForwardsLoggerLevel() {
        var globalLevel = LOGGER.level();
        var property = System.getProperty(Logger.LEVEL_PROPERTY);
        var console = Console.quiet();
        var scoped = Logger.create(Level.ERROR);
        try (var logging = Logger.bind(scoped)) {
            var builder = MavenCommand.builder().directory(directory).console(console)
                    .addArgument("-Dlog.level=ERROR");
            scoped.level(Level.DEBUG);
            assertThat(builder.build().command(), hasItem("-Dlog.level=DEBUG"));
            assertThat(builder.build().command(), hasItem("--debug"));
            scoped.level(Level.VERBOSE);
            assertThat(builder.build().command(), hasItem("-Dlog.level=VERBOSE"));
            assertThat(builder.build().command(), not(hasItem("--debug")));
            var command = builder.build().command();
            assertThat(command.indexOf("-Dlog.level=VERBOSE"), greaterThan(command.indexOf("-Dlog.level=ERROR")));
        }
        assertThat(LOGGER.level(), is(globalLevel));
        assertThat(System.getProperty(Logger.LEVEL_PROPERTY), is(property));
    }

    @Test
    void testForwardsEffectiveAnsi() {
        AnsiState.disable();
        var ansi = System.getProperty(AnsiState.PROPERTY);
        var force = System.getProperty("jansi.force");
        List<String> command;
        try {
            command = MavenCommand.builder().directory(directory).console(Console.quiet())
                    .addArgument("-Dio.helidon.build.ansi=true")
                    .addArgument("-Djansi.force=true")
                    .build()
                    .command();
        } finally {
            AnsiState.reset();
        }
        assertThat(command.indexOf("-Dio.helidon.build.ansi=false"), greaterThan(command.indexOf("-Dio.helidon.build.ansi=true")));
        assertThat(command.indexOf("-Djansi.force=false"), greaterThan(command.indexOf("-Djansi.force=true")));
        assertThat(System.getProperty(AnsiState.PROPERTY), is(ansi));
        assertThat(System.getProperty("jansi.force"), is(force));
    }
}
