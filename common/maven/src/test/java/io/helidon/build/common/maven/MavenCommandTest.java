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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MavenCommandTest {

    private static final Logger LOGGER = Logger.global();

    @TempDir
    private Path directory;

    @Test
    void testChildReceivesOwningLoggersEffectiveLevel() {
        Level globalLevel = LOGGER.level();
        String property = System.getProperty(Logger.LEVEL_PROPERTY);
        Console console = Console.builder()
                .build();
        Logger scoped = Logger.create(console.out().printStream(), console.err().printStream(), Level.ERROR);
        try (Logger.Binding logging = Logger.bind(scoped)) {
            MavenCommand.Builder builder = MavenCommand.builder().directory(directory).console(console);
            scoped.level(Level.DEBUG);
            assertTrue(builder.build().command().contains("-Dlog.level=DEBUG"));
            assertTrue(builder.build().command().contains("--debug"));
            scoped.level(Level.VERBOSE);
            assertTrue(builder.build().command().contains("-Dlog.level=VERBOSE"));
            org.junit.jupiter.api.Assertions.assertFalse(builder.build().command().contains("--debug"));
        }
        assertEquals(globalLevel, LOGGER.level());
        assertEquals(property, System.getProperty(Logger.LEVEL_PROPERTY));
    }
    @Test
    void testChildAnsiSettingsOverrideContradictoryForwardedProperties() {
        AnsiState.disable();
        String ansi = System.getProperty(AnsiState.PROPERTY);
        String force = System.getProperty("jansi.force");
        String log = System.getProperty(Logger.LEVEL_PROPERTY);
        Console console = Console.builder()
                .build();
        List<String> command;
        try {
            Logger logger = Logger.create(console.out().printStream(), console.err().printStream(), Level.WARN);
            command = Logger.callWith(logger, () -> MavenCommand.builder().directory(directory).console(console)
                    .addArgument("-Dio.helidon.build.ansi=true")
                    .addArgument("-Djansi.force=true")
                    .addArgument("-Dlog.level=DEBUG")
                    .build()
                    .command());
        } finally {
            AnsiState.reset();
        }
        assertTrue(command.indexOf("-Dio.helidon.build.ansi=false") > command.indexOf("-Dio.helidon.build.ansi=true"));
        assertTrue(command.indexOf("-Djansi.force=false") > command.indexOf("-Djansi.force=true"));
        assertTrue(command.indexOf("-Dlog.level=WARN") > command.indexOf("-Dlog.level=DEBUG"));
        assertTrue(command.contains("--batch-mode"));
        assertEquals(ansi, System.getProperty(AnsiState.PROPERTY));
        assertEquals(force, System.getProperty("jansi.force"));
        assertEquals(log, System.getProperty(Logger.LEVEL_PROPERTY));
    }
}
