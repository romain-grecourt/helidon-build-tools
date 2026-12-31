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
import javax.inject.Provider;
import javax.inject.Singleton;

import io.helidon.build.common.console.Console;

import org.codehaus.plexus.logging.Logger;

/**
 * Provides a container-scoped Maven console.
 */
@Named("default")
@Singleton
public class MavenConsoleProvider implements Provider<Console> {
    private final Console console;

    /**
     * Create a provider backed by the injected Plexus logger.
     * Plexus uses this constructor to instantiate the provider.
     *
     * @param logger Plexus logger
     */
    @Inject
    public MavenConsoleProvider(Logger logger) {
        console = new MavenConsole(logger);
    }

    @Override
    public Console get() {
        return console;
    }
}
