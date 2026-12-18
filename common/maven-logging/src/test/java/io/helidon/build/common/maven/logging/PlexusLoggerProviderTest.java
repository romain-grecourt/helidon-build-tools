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
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.sameInstance;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PlexusLoggerProviderTest {

    @Test
    void testInjectsScopedServices() throws Exception {
        var first = container(mock(org.codehaus.plexus.logging.Logger.class));
        var second = container(mock(org.codehaus.plexus.logging.Logger.class));
        try {
            var firstConsumer = first.lookup(Consumer.class);
            var secondConsumer = second.lookup(Consumer.class);
            assertThat(firstConsumer.console, sameInstance(first.lookup(Console.class)));
            assertThat(secondConsumer.console, sameInstance(second.lookup(Console.class)));
            assertThat(firstConsumer.console, not(sameInstance(secondConsumer.console)));
            assertThat(firstConsumer.logger, sameInstance(first.lookup(Logger.class)));
            assertThat(secondConsumer.logger, sameInstance(second.lookup(Logger.class)));
            assertThat(firstConsumer.logger, not(sameInstance(secondConsumer.logger)));
        } finally {
            second.dispose();
            first.dispose();
        }
    }

    private static DefaultPlexusContainer container(org.codehaus.plexus.logging.Logger logger) throws Exception {
        var container = new DefaultPlexusContainer(new DefaultContainerConfiguration()
                .setClassPathScanning(PlexusConstants.SCANNING_INDEX));
        var manager = mock(LoggerManager.class);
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
