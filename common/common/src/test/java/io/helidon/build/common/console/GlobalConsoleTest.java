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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.file.Path;
import java.time.Duration;

import io.helidon.build.common.JavaInvocation;
import io.helidon.build.common.ansi.AnsiState;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;

/**
 * Tests {@link GlobalConsole}.
 */
class GlobalConsoleTest {
    private static final Charset WINDOWS_1252 = Charset.forName("windows-1252");

    @AfterEach
    void resetAnsi() {
        AnsiState.reset();
    }

    @Test
    void testTerminalOutputUsesHostEncoding() throws Exception {
        var bytes = new ByteArrayOutputStream();
        try (var process = JavaInvocation.create()
                .executable(Path.of(System.getProperty("java.home"), "bin", "java"))
                .jvmArgs("-Dio.helidon.build.fast.streams=true", "-cp", System.getProperty("java.class.path"))
                .mainClass(TerminalOutputChild.class.getName())
                .output(Console.Output.create(bytes))
                .start()) {
            process.await(Duration.ofSeconds(10));
        }
        byte[] expected = {(byte) 0xe9, 'X', (byte) 0xe9, (byte) 0xc3, (byte) 0xa9, (byte) 0xe9, 'Y'};
        assertThat(bytes.toByteArray(), is(expected));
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
        Console.runWith(Console.global(), () -> assertThat(Console.current(), sameInstance(fallback)));
        assertThat(Console.current(), sameInstance(fallback));
    }

    @Test
    void testRestoresNestedBinding() {
        var global = Console.global();
        var original = Console.current();
        var first = Console.builder().build();
        var second = Console.builder().build();
        Console.runWith(first, () -> Console.runWith(global, () -> {
            assertThat(Console.current(), sameInstance(first));
            assertThat(global.out(), sameInstance(first.out()));
            Console.runWith(second, () -> {
                assertThat(Console.current(), sameInstance(second));
                assertThat(global.out(), sameInstance(second.out()));
                assertThat(global.err(), sameInstance(second.err()));
            });
            assertThat(global.out(), sameInstance(first.out()));
        }));
        assertThat(Console.current(), sameInstance(original));
    }

    @Test
    void testReturnsCustomConsole() {
        var global = Console.global();
        var first = Console.builder().build();
        var second = Console.builder().build();
        var custom = new CustomConsole(first);
        Console.runWith(custom, () -> {
            assertThat(Console.current(), sameInstance(custom));
            assertThat(global.out(), sameInstance(first.out()));
            custom.console = second;
            assertThat(global.out(), sameInstance(second.out()));
        });
    }

    @Test
    void testCachedChannelsStayBound() throws Exception {
        var recorded = ConsoleRecorder.create(Console.builder()
                .input((byte) 42)
                .build());
        var global = Console.global();
        class Channels {
            final Console.Input in = global.in();
            final Console.Output out = global.out();
            final Console.Output err = global.err();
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

    public static final class TerminalOutputChild {
        public static void main(String[] args) throws IOException {
            System.setProperty("stdout.encoding", WINDOWS_1252.name());
            var recorder = ConsoleRecorder.create(Console.global());
            var output = TerminalControl.create(recorder.out());
            output.print("é");
            var encoded = "é".getBytes(UTF_8);
            try (var first = output.printStream(); var second = output.printStream()) {
                first.write(encoded[0]);
                second.write('X');
                first.write(encoded[1]);
            }
            try (var raw = output.outputStream()) {
                raw.write(encoded);
            }
            var filtered = output.filterLines(line -> true).filterLines(line -> true);
            try (var text = filtered.outputStream()) {
                text.write(encoded);
            }
            output.print("Y");
            assertThat(recorder.stdOut(), is("éXéééY"));
        }
    }

    private static final class CustomConsole implements Console {
        private Console console;

        CustomConsole(Console console) {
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
