/*
 * Copyright (c) 2026 Oracle and/or its affiliates.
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
package io.helidon.build.common.maven.logging;

import java.util.List;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.Logger.Recorder;

import org.codehaus.plexus.logging.console.ConsoleLogger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static io.helidon.build.common.ansi.AnsiEscapes.strip;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlexusLoggerTest {

    private Console.Binding binding;

    @BeforeEach
    void bindPlainConsole() {
        binding = Console.bind(Console.builder()
                .ansi(false)
                .build());
    }

    @AfterEach
    void closeBinding() {
        binding.close();
    }

    @Test
    void testScopedLoggerCapturesRendererAndUsesNativeThreshold() {
        org.codehaus.plexus.logging.Logger firstPlexusLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(firstPlexusLogger.isWarnEnabled()).thenReturn(true);

        Logger firstLogger = new PlexusLoggerProvider(firstPlexusLogger).get();

        org.codehaus.plexus.logging.Logger secondPlexusLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(secondPlexusLogger.isDebugEnabled()).thenReturn(true);
        Logger secondLogger = new PlexusLoggerProvider(secondPlexusLogger).get();
        when(firstPlexusLogger.isDebugEnabled()).thenReturn(true);
        when(firstPlexusLogger.isInfoEnabled()).thenReturn(true);

        firstLogger.info("$(red visible)");
        firstLogger.warn("$(blue scoped)");
        secondLogger.debug("$(blue independent)");

        verify(firstPlexusLogger).info("visible");
        verify(firstPlexusLogger).warn("WARNING: scoped");
        verify(secondPlexusLogger, never()).warn(anyString());
        verify(secondPlexusLogger).debug("independent");
    }

    @Test
    void testNativeThresholdMappingAndRecordingAcrossLoggers() {
        ConsoleLogger nativeLogger = new ConsoleLogger(org.codehaus.plexus.logging.Logger.LEVEL_WARN, "test");
        PlexusLoggerProvider provider = new PlexusLoggerProvider(nativeLogger);
        Logger logger = provider.get();
        assertSame(logger, provider.get());
        assertEquals(Level.WARN, logger.level());
        assertSame(logger, logger.level(Level.DEBUG));
        assertEquals(org.codehaus.plexus.logging.Logger.LEVEL_DEBUG, nativeLogger.getThreshold());
        org.junit.jupiter.api.Assertions.assertTrue(nativeLogger.isDebugEnabled());
        logger.level(Level.WARN);
        Logger common = Logger.create(PrintStreams.STDOUT, PrintStreams.STDERR, Level.ERROR, AnsiState.enabled());
        try (Recorder outer = Logger.recorder(Level.DEBUG).start()) {
            logger.debug("maven hidden by native threshold");
            common.info("common hidden");
            try (Recorder inner = Logger.recorder(Level.DEBUG).start()) {
                logger.info("inner Maven entry");
                common.debug("inner common entry");
                assertEquals(List.of("inner Maven entry", "inner common entry"),
                        inner.entries().stream().map(s -> strip(s)).collect(java.util.stream.Collectors.toList()));
            }
            assertEquals(List.of("maven hidden by native threshold", "common hidden"), outer.entries());
        }
        for (Level level : Level.values()) {
            logger.level(level);
            int expected = level == Level.DEBUG || level == Level.VERBOSE ? org.codehaus.plexus.logging.Logger.LEVEL_DEBUG
                    : level == Level.INFO ? org.codehaus.plexus.logging.Logger.LEVEL_INFO
                    : level == Level.WARN ? org.codehaus.plexus.logging.Logger.LEVEL_WARN
                    : org.codehaus.plexus.logging.Logger.LEVEL_ERROR;
            assertEquals(expected, nativeLogger.getThreshold());
        }
    }

    @Test
    void testRecorderReceivesHiddenEntriesAndThrowableIsPassedToPlexus() {
        org.codehaus.plexus.logging.Logger plexusLogger = mock(org.codehaus.plexus.logging.Logger.class);
        Logger logger = new PlexusLoggerProvider(plexusLogger).get().level(Level.WARN);
        IllegalStateException thrown = new IllegalStateException("failure");

        try (Recorder recorder = Logger.recorder(Level.DEBUG).start()) {
            logger.debug("$(blue hidden) %s", "entry");
            assertEquals(("hidden entry")
                    + System.lineSeparator(), recorder.output());
        }
        logger.error(thrown, "$(red failed) %s", "operation");

        verify(plexusLogger, never()).debug(anyString());
        verify(plexusLogger).error("ERROR: failed operation", thrown);
    }
}
