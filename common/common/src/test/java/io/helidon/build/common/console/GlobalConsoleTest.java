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

import java.io.ByteArrayInputStream;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.ansi.AnsiState;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests {@link GlobalConsole}.
 */
class GlobalConsoleTest {

    @AfterEach
    void resetAnsi() {
        AnsiState.reset();
    }

    @Test
    void testProcessOutputFollowsAnsi() {
        var fallback = Console.current();
        AnsiState.enable();
        assertThat(fallback.out().renderText("$(red live)"), is("\033[31mlive\033[m"));
        assertThat(fallback.err().renderText("$(red live)"), is("\033[31mlive\033[m"));

        AnsiState.disable();
        assertThat(fallback.out().renderText("$(red live)"), is("live"));
        assertThat(fallback.err().renderText("$(red live)"), is("live"));
    }

    @Test
    void testKeepsSystemStreams() {
        var out = System.out;
        var err = System.err;

        AnsiState.enable();
        Console.current();

        assertThat(System.out, sameInstance(out));
        assertThat(System.err, sameInstance(err));
    }

    @Test
    void testBindsGlobalToFallback() {
        var fallback = Console.current();
        try (var binding = Console.bind(Console.global())) {
            assertThat(binding.value(), sameInstance(fallback));
            assertThat(Console.current(), sameInstance(fallback));
        }
        assertThat(Console.current(), sameInstance(fallback));
    }

    @Test
    void testRestoresNestedBinding() {
        var global = Console.global();
        var original = Console.current();
        var first = Console.builder().build();
        var second = Console.builder().build();
        try (var outer = Console.bind(first);
             var captured = Console.bind(global)) {
            assertThat(outer.value(), sameInstance(first));
            assertThat(Console.current(), sameInstance(first));
            assertThat(global.out(), sameInstance(first.out()));
            try (var inner = Console.bind(second)) {
                assertThat(captured.value(), sameInstance(first));
                assertThat(inner.value(), sameInstance(second));
                assertThat(global.out(), sameInstance(second.out()));
                assertThat(global.err(), sameInstance(second.err()));
            }
            assertThat(global.out(), sameInstance(first.out()));
        }
        assertThat(Console.current(), sameInstance(original));
    }

    @Test
    void testReturnsCustomConsole() {
        var global = Console.global();
        var first = Console.builder().build();
        var second = Console.builder().build();
        var custom = new CustomConsole(first);
        try (var binding = Console.bind(custom)) {
            assertThat(binding.value(), sameInstance(custom));
            assertThat(Console.current(), sameInstance(custom));
            assertThat(global.out(), sameInstance(first.out()));
            custom.console = second;
            assertThat(global.out(), sameInstance(second.out()));
        }
    }

    @Test
    void testCachedChannelsStayBound() throws Exception {
        var recorded = ConsoleRecorder.create(Console.builder()
                .input(Console.Input.create(new ByteArrayInputStream(new byte[]{42})))
                .build());
        var global = Console.global();
        class Channels {
            private final Console.Input in = global.in();
            private final Console.Output out = global.out();
            private final Console.Output err = global.err();
        }
        var channels = Console.callWith(recorded, Channels::new);
        Console.runWith(Console.quiet(), () -> {
            assertThat(global.in().read(), is(-1));
            assertThat(channels.in.read(), is(42));
            channels.out.print("output");
            channels.err.print("error");
        });
        assertThat(recorded.stdOut(), is("output"));
        assertThat(recorded.stdErr(), is("error"));
    }

    @Test
    void testRejectsInvalidBindingClosure() throws Exception {
        var outer = Console.bind(Console.quiet());
        try (outer; var inner = Console.bind(Console.builder().build())) {
            assertThrows(IllegalStateException.class, outer::close);
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class, inner::close))
                    .get(5, TimeUnit.SECONDS);
        }
        assertThrows(IllegalStateException.class, outer::close);
    }

    @Test
    void testBindingsStayOnTheirThread() throws Exception {
        var fallback = Console.current();
        var inherited = new CompletableFuture<Console>();
        Console.runWith(Console.quiet(), () -> {
            new Thread(() -> inherited.complete(Console.current())).start();
            assertThat(inherited.get(5, TimeUnit.SECONDS), sameInstance(fallback));
        });
    }

    private static final class CustomConsole implements Console {
        private Console console;

        private CustomConsole(Console console) {
            this.console = console;
        }

        @Override
        public Console.Input in() {
            return console.in();
        }

        @Override
        public Console.Output out() {
            return console.out();
        }

        @Override
        public Console.Output err() {
            return console.err();
        }
    }
}
