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

import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.test.utils.AmbientExtension;

import org.codehaus.plexus.logging.console.ConsoleLogger;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(AmbientExtension.class)
class PlexusLoggerTest {

    @BeforeAll
    static void plainOutput() {
        AnsiState.disable();
    }

    @Test
    void testHonorsNativeThreshold() {
        var firstPlexusLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(firstPlexusLogger.isWarnEnabled()).thenReturn(true);

        var firstLogger = new PlexusLoggerProvider(firstPlexusLogger).get();

        var secondPlexusLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(secondPlexusLogger.isDebugEnabled()).thenReturn(true);
        AnsiState.enable();
        var secondLogger = new PlexusLoggerProvider(secondPlexusLogger).get();
        when(firstPlexusLogger.isDebugEnabled()).thenReturn(true);
        when(firstPlexusLogger.isInfoEnabled()).thenReturn(true);

        firstLogger.info("$(red visible)");
        firstLogger.warn("$(blue scoped)");
        secondLogger.debug("$(blue independent)");

        verify(firstPlexusLogger).info("visible");
        verify(firstPlexusLogger).warn("scoped");
        verify(secondPlexusLogger, never()).warn(anyString());
        verify(secondPlexusLogger).debug("\033[34mindependent\033[m");
    }

    @Test
    void testMapsNativeThresholds() {
        var nativeLogger = new ConsoleLogger(org.codehaus.plexus.logging.Logger.LEVEL_WARN, "test");
        var provider = new PlexusLoggerProvider(nativeLogger);
        var logger = provider.get();
        assertThat(provider.get(), sameInstance(logger));
        assertThat(logger.level(), is(Level.WARN));
        assertThat(logger.level(Level.DEBUG), sameInstance(logger));
        assertThat(nativeLogger.getThreshold(), is(org.codehaus.plexus.logging.Logger.LEVEL_DEBUG));
        assertThat(nativeLogger.isDebugEnabled(), is(true));
        logger.level(Level.WARN);
        for (var level : Level.values()) {
            logger.level(level);
            var expected = level == Level.DEBUG || level == Level.VERBOSE ? org.codehaus.plexus.logging.Logger.LEVEL_DEBUG
                    : level == Level.INFO ? org.codehaus.plexus.logging.Logger.LEVEL_INFO
                    : level == Level.WARN ? org.codehaus.plexus.logging.Logger.LEVEL_WARN
                    : org.codehaus.plexus.logging.Logger.LEVEL_ERROR;
            assertThat(nativeLogger.getThreshold(), is(expected));
        }
    }

    @Test
    void testMapsNativeLogCalls() {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        var logger = new PlexusLogger(nativeLogger);

        logger.debug("debug");
        logger.verbose("verbose");
        logger.info("info");
        logger.warn("warning");

        verify(nativeLogger).debug("debug");
        verify(nativeLogger).debug("verbose");
        verify(nativeLogger).info("info");
        verify(nativeLogger).warn("warning");
    }

    @Test
    void testMultilineMessage() {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(nativeLogger.isInfoEnabled()).thenReturn(true);
        var logger = new PlexusLogger(nativeLogger);

        logger.info("%nExecuting $(cyan %s)%n", "command");

        var calls = inOrder(nativeLogger);
        calls.verify(nativeLogger).info("");
        calls.verify(nativeLogger).info("Executing command");
        calls.verify(nativeLogger).info("");
        calls.verifyNoMoreInteractions();
    }

    @Test
    void testForwardsThrowables() {
        var plexusLogger = mock(org.codehaus.plexus.logging.Logger.class);
        var logger = new PlexusLoggerProvider(plexusLogger).get().level(Level.WARN);
        var thrown = new IllegalStateException("failure");

        logger.debug("$(blue hidden) %s", "entry");
        logger.error(thrown, "$(red failed) %s%ntry again", "operation");

        verify(plexusLogger, never()).debug(anyString());
        verify(plexusLogger).error("failed operation" + System.lineSeparator() + "try again", thrown);
        verify(plexusLogger, never()).error(anyString());
    }

    @Test
    void testForwardsDebugThrowableOnce() {
        var nativeLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(nativeLogger.isDebugEnabled()).thenReturn(true);
        var logger = new PlexusLogger(nativeLogger);
        var thrown = new IllegalStateException("failure");

        logger.log(Level.DEBUG, thrown, "$(blue failed) %s", "operation");

        var calls = inOrder(nativeLogger);
        calls.verify(nativeLogger).debug("failed operation", thrown);
        calls.verifyNoMoreInteractions();
    }
}
