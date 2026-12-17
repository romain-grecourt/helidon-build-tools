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
package io.helidon.build.common.console;

import java.io.PrintStream;

import io.helidon.build.common.ansi.AnsiState;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests process fallback initialization.
 */
class GlobalConsoleTest {

    @AfterEach
    void resetAnsi() {
        AnsiState.reset();
    }

    @Test
    void processChannelsAndTheirCopiesFollowAnsiState() {
        Console fallback = Console.current();
        AnsiState.enable();
        Console copy = Console.builder().from(Console.global()).build();
        assertThat(fallback.out().renderText("$(red live)"), is("\033[31mlive\033[m"));
        assertThat(fallback.err().renderText("$(red live)"), is("\033[31mlive\033[m"));

        AnsiState.disable();
        assertThat(fallback.out().renderText("$(red live)"), is("live"));
        assertThat(fallback.err().renderText("$(red live)"), is("live"));
        assertThat(copy.out().renderText("$(red live)"), is("live"));
        assertThat(copy.err().renderText("$(red live)"), is("live"));
    }

    @Test
    void resolvingTheProcessConsoleKeepsTheSystemStreams() {
        PrintStream out = System.out;
        PrintStream err = System.err;

        AnsiState.enable();
        Console.current();

        assertThat(System.out, sameInstance(out));
        assertThat(System.err, sameInstance(err));
    }
}
