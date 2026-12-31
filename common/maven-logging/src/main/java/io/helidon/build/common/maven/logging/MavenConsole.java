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

import java.util.Objects;

import io.helidon.build.common.console.Console;

import org.codehaus.plexus.logging.Logger;

/**
 * Fixed console backed by a native Maven logger.
 */
final class MavenConsole implements Console {
    private final Input input;
    private final Output output;
    private final Output error;

    /**
     * Capture the current input, rendering, and recording context.
     *
     * @param logger native Maven logger
     */
    MavenConsole(Logger logger) {
        Objects.requireNonNull(logger, "logger is null");
        Console context = Console.current();
        this.input = context.in();
        this.output = Output.lines(logger::info, context.out().renderer());
        this.error = Output.lines(logger::warn, context.err().renderer());
    }

    @Override
    public Console.Input in() {
        return input;
    }

    @Override
    public Console.Output out() {
        return output;
    }

    @Override
    public Console.Output err() {
        return error;
    }
}
