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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConsoleRecorderTest {
    @Test
    void testDecodesChannelsSeparately() throws IOException {
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        var console = ConsoleRecorder.create(Console.builder().output(stdout).error(stderr).build());
        var outBytes = "é".getBytes(UTF_8);
        var errBytes = "🙂".getBytes(UTF_8);

        try (var out = console.out().outputStream(); var err = console.err().outputStream()) {
            out.write(outBytes[0]);
            err.write(errBytes[0]);
            assertThat(console.output(), is(""));
            err.write(errBytes, 1, errBytes.length - 1);
            out.write(outBytes, 1, outBytes.length - 1);
        }

        assertThat(stdout.toString(UTF_8), is("é"));
        assertThat(stderr.toString(UTF_8), is("🙂"));
        assertThat(console.stdOut(), is("é"));
        assertThat(console.stdErr(), is("🙂"));
        assertThat(console.output(), is("🙂é"));
    }

    @Test
    void testDecodesStreamsSeparately() throws IOException {
        var recorded = ConsoleRecorder.create(Console.quiet());
        var bytes = "é".getBytes(UTF_8);

        try (var first = recorded.out().outputStream(); var second = recorded.out().outputStream()) {
            first.write(bytes[0]);
            second.write('X');
            first.write(bytes[1]);
            first.close();
            assertThrows(IOException.class, () -> first.write('Y'));
            second.write('Z');
        }

        assertThat(recorded.stdOut(), is("XéZ"));
        assertThat(recorded.output(), is("XéZ"));
    }

    @Test
    void testFinalizesCaptureWhenDestinationCloseFails() throws IOException {
        var failure = new IOException("flush failed");
        var destination = new ByteArrayOutputStream() {
            @Override
            public void flush() throws IOException {
                throw failure;
            }
        };
        var recorded = ConsoleRecorder.create(Console.builder().output(destination).build());
        var stream = recorded.out().outputStream();
        stream.write(0xc3);

        assertThat(assertThrows(IOException.class, stream::close), sameInstance(failure));
        stream.close();
        assertThat(recorded.stdOut(), is("�"));
    }

    @Test
    void testReadsDontDrain() {
        var recorded = ConsoleRecorder.create(Console.quiet());
        recorded.out().print("output");
        recorded.err().print("error");

        assertThat(recorded.stdOut(), is("output"));
        assertThat(recorded.stdErr(), is("error"));
        var snapshot = recorded.output();
        assertThat(snapshot, is("outputerror"));
        assertThat(recorded.output(), is(snapshot));
    }

    @Test
    void testRecordsSharedChannels() {
        var recorded = ConsoleRecorder.create(Console.quiet());
        var replacement = new ByteArrayOutputStream();
        var derived = Console.create(recorded, replacement, null);

        derived.out().println("replaced");
        derived.err().println("error");

        assertThat(replacement.toString(UTF_8), is("replaced" + System.lineSeparator()));
        assertThat(recorded.output(), is("error" + System.lineSeparator()));
    }

    @Test
    void testKeepsChannelsAcrossBindings() {
        var bytes = new ByteArrayOutputStream();
        var source = Console.builder()
                .input((byte) 42)
                .output(bytes)
                .build();
        var recorder = Console.callWith(source, () -> ConsoleRecorder.create(Console.global()));
        Console.runWith(Console.quiet(), () -> {
            assertThat(recorder.in(), sameInstance(source.in()));
            recorder.out().print("recorded");
        });
        assertThat(recorder.stdOut(), is("recorded"));
        assertThat(bytes.toString(UTF_8), is("recorded"));
    }

    @Test
    void testKeepsLiveRenderer() {
        var output = Console.Output.create(new ByteArrayOutputStream(), Ansi.global());
        AnsiState.disable();
        try {
            var source = Console.builder().output(output).build();
            var recorder = ConsoleRecorder.create(source);

            recorder.out().render("$(red plain)");
            AnsiState.enable();
            recorder.out().render("$(red styled)");

            assertThat(recorder.output(), is("plain\033[31mstyled\033[m"));
        } finally {
            AnsiState.reset();
        }
    }

    @Test
    void testRecordsConcurrentWrites() throws Exception {
        var recorded = ConsoleRecorder.create(Console.quiet());
        var first = CompletableFuture.runAsync(() -> {
            for (var i = 0; i < 100; i++) {
                recorded.out().print("A");
            }
        });
        var second = CompletableFuture.runAsync(() -> {
            for (var i = 0; i < 100; i++) {
                recorded.err().print("B");
                var snapshot = recorded.output();
                assertThat(snapshot.replace("A", ""), is("B".repeat(i + 1)));
            }
        });
        CompletableFuture.allOf(first, second).get(5, TimeUnit.SECONDS);
        assertThat(recorded.stdOut(), is("A".repeat(100)));
        assertThat(recorded.stdErr(), is("B".repeat(100)));
        assertThat(recorded.output().length(), is(200));
    }
}
