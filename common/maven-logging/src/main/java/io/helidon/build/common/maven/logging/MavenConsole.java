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

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.common.console.ConsoleRecorder;

/**
 * Fixed console backed by a native Maven logger.
 */
public final class MavenConsole implements Console {
    private final Console channels;

    /**
     * Capture the current input, rendering, and recording context.
     *
     * @param logger native Maven logger
     */
    public MavenConsole(org.codehaus.plexus.logging.Logger logger) {
        Objects.requireNonNull(logger, "logger is null");
        Console context = Console.global().detach();
        this.channels = Console.builder()
                .from(context)
                .output(OutputStreams.lines((line, terminator) -> logger.info(line)))
                .error(OutputStreams.lines((line, terminator) -> logger.warn(line)))
                .build();
    }

    @Override
    public ConsoleInput in() {
        return channels.in();
    }

    @Override
    public ConsoleOutput out() {
        return channels.out();
    }

    @Override
    public ConsoleOutput err() {
        return channels.err();
    }

    @Override
    public boolean ansi() {
        return channels.ansi();
    }

    @Override
    public ConsoleRecorder recorder() {
        return channels.recorder();
    }

    @Override
    public MavenConsole detach() {
        return this;
    }
}
