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

import javax.inject.Inject;
import javax.inject.Named;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;

import org.codehaus.plexus.DefaultContainerConfiguration;
import org.codehaus.plexus.DefaultPlexusContainer;
import org.codehaus.plexus.PlexusConstants;
import org.codehaus.plexus.logging.LoggerManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PlexusLoggerProviderTest {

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
    void testContainerLookupAndConstructorInjectionShareScopedLogger() throws Exception {
        org.codehaus.plexus.logging.Logger firstPlexusLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(firstPlexusLogger.isWarnEnabled()).thenReturn(true);
        org.codehaus.plexus.logging.Logger secondPlexusLogger = mock(org.codehaus.plexus.logging.Logger.class);
        when(secondPlexusLogger.isDebugEnabled()).thenReturn(true);

        DefaultPlexusContainer first = container(firstPlexusLogger);
        DefaultPlexusContainer second = container(secondPlexusLogger);
        try {
            Console firstConsole = first.lookup(Console.class);
            Console secondConsole = second.lookup(Console.class);
            assertSame(firstConsole, first.lookup(Console.class));
            assertSame(firstConsole, first.lookup(Consumer.class).console);
            assertSame(secondConsole, second.lookup(Consumer.class).console);
            assertNotSame(firstConsole, secondConsole);
            assertNotSame(Console.global(), firstConsole);
            firstConsole.out().println("literal first");
            secondConsole.err().println("literal second");
            verify(firstPlexusLogger).info("literal first");
            verify(secondPlexusLogger).warn("literal second");
            verify(secondPlexusLogger, never()).info("literal first");
            Logger firstLogger = first.lookup(Logger.class);
            Logger secondLogger = second.lookup(Logger.class);
            assertSame(firstLogger, first.lookup(Logger.class));
            assertSame(firstLogger, first.lookup(Consumer.class).logger);
            assertSame(secondLogger, second.lookup(Consumer.class).logger);
            assertNotSame(firstLogger, secondLogger);
            assertNotSame(Logger.global(), firstLogger);

            when(firstPlexusLogger.isDebugEnabled()).thenReturn(true);
            firstLogger.info("visible");
            firstLogger.warn("first");
            secondLogger.debug("second");

            verify(firstPlexusLogger).info("visible");
            verify(firstPlexusLogger).warn("WARNING: first");
            verify(secondPlexusLogger).debug("second");
            verify(secondPlexusLogger, never()).warn("first");
        } finally {
            second.dispose();
            first.dispose();
        }
    }

    private static DefaultPlexusContainer container(org.codehaus.plexus.logging.Logger logger) throws Exception {
        DefaultPlexusContainer container = new DefaultPlexusContainer(new DefaultContainerConfiguration()
                .setClassPathScanning(PlexusConstants.SCANNING_INDEX));
        LoggerManager manager = mock(LoggerManager.class);
        when(manager.getLoggerForComponent(anyString())).thenReturn(logger);
        when(manager.getLoggerForComponent(anyString(), nullable(String.class))).thenReturn(logger);
        container.setLoggerManager(manager);
        return container;
    }

    @Named
    public static class Consumer {
        private final Logger logger;
        private final Console console;

        @Inject
        public Consumer(Logger logger, Console console) {
            this.logger = logger;
            this.console = console;
        }
    }
}
