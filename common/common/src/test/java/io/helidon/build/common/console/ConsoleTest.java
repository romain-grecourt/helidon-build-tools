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
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;

import io.helidon.build.common.Ambient;
import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiState;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ConsoleTest {
    @Test
    void testQuietIsShared() throws IOException {
        var destination = new ByteArrayOutputStream();
        var bound = Console.builder().output(destination).error(destination).build();
        var quiet = Console.quiet();

        Console.runWith(bound, () -> {
            assertThat(Console.quiet(), sameInstance(quiet));
            assertThat(quiet.in().read(), is(-1));
            assertThat(quiet.out().renderText("$(red plain)"), is("plain"));
            quiet.out().print("discarded");
            quiet.err().print("discarded");
        });

        assertThat(destination.toString(UTF_8), is(""));
    }

    @Test
    void testDetachesGlobalConsole() {
        var explicit = Console.quiet();
        var bound = Console.builder().build();
        Console.runWith(bound, () -> {
            assertThat(Console.detach(Console.global()), sameInstance(bound));
            assertThat(Console.detach(explicit), sameInstance(explicit));
        });
        assertThat(Console.detach(Console.global()), sameInstance(Console.current()));
        assertThrows(NullPointerException.class, () -> Console.detach(null));
    }

    @Test
    void testRestoresAfterCheckedFailure() {
        var previous = Console.current();
        var quiet = Console.quiet();
        var failure = new IOException("failed");

        var thrown = assertThrows(IOException.class, () -> Console.runWith(quiet, () -> {
            assertThat(Console.current(), sameInstance(quiet));
            throw failure;
        }));

        assertThat(thrown, sameInstance(failure));
        assertThat(Console.current(), sameInstance(previous));
    }

    @Test
    void testCallWith() {
        var previous = Console.current();
        var console = Console.builder().build();

        var result = Console.callWith(console, Console::current);

        assertThat(result, sameInstance(console));
        assertThat(Console.current(), sameInstance(previous));
    }

    @Test
    void testCallWithFailure() {
        var previous = Console.current();
        var console = Console.builder().build();
        var failure = new IOException("failed");

        var thrown = assertThrows(IOException.class, () -> Console.callWith(console, () -> {
            assertThat(Console.current(), sameInstance(console));
            throw failure;
        }));

        assertThat(thrown, sameInstance(failure));
        assertThat(Console.current(), sameInstance(previous));
    }

    @Test
    void testFlushesBothOutputs() {
        var out = new TrackingOutputStream();
        var err = new TrackingOutputStream();

        Console.builder().output(out).error(err).build().flush();

        assertThat(out.flushes, is(1));
        assertThat(err.flushes, is(1));
    }

    @Test
    void testFromCapturesImmediately() {
        var first = Console.builder()
                .input((byte) 42)
                .build();
        var builder = Console.callWith(first, () -> Console.builder().from(Console.global()));
        var bound = Console.builder().build();
        Console.runWith(bound, () -> {
            var captured = builder.build();
            assertThat(captured.in(), sameInstance(first.in()));
            assertThat(captured.out(), sameInstance(first.out()));
            assertThat(captured.err(), sameInstance(first.err()));

            var replacement = builder.from(Console.global()).build();
            assertThat(replacement.out(), sameInstance(bound.out()));
            assertThat(captured.out(), sameInstance(first.out()));
        });
    }

    @Test
    void testReplacementKeepsRenderer() {
        var source = Console.builder()
                .output(Ansi.ansi())
                .build();
        var stdout = new ByteArrayOutputStream();
        var stderr = new ByteArrayOutputStream();
        var console = Console.create(source, stdout, stderr);

        console.out().render("$(red styled)");
        console.err().render("$(red plain)");

        assertThat(stdout.toString(UTF_8), is("\033[31mstyled\033[m"));
        assertThat(stderr.toString(UTF_8), is("plain"));
    }

    @Test
    void testCreateCapturesGlobalConsole() {
        var source = Console.builder().input("input").build();
        var replacement = Console.Output.buffered();
        var console = Console.callWith(source, () -> Console.create(Console.global(), replacement, null));

        assertThat(console.in(), sameInstance(source.in()));
        assertThat(console.out(), sameInstance(replacement));
        assertThat(console.err(), sameInstance(source.err()));
        Console.runWith(source, () -> assertThat(Console.create(Console.global(), (Console.Output) null, null),
                                                 sameInstance(source)));
    }

    @Test
    void testFilterLinesPreservesTerminators() throws IOException {
        var output = Console.Output.buffered(Ansi.plain());
        var filtered = output.filterLines(line -> !line.equals("drop"), line -> "[" + line + "]");

        filtered.print("direct");
        try (var stream = filtered.outputStream()) {
            stream.write("first\r\ndrop\r\nlast".getBytes(UTF_8));
            stream.flush();
            assertThat(output.text(), is("[first]\r\n"));
        }
        assertThat(output.text(), is("[first]\r\n[last]"));
        filtered.println();
        assertThat(output.text(), is("[first]\r\n[last][direct]" + System.lineSeparator()));
    }

    @Test
    void testReadsBytesAndLines() throws IOException {
        var input = Console.Input.create(new ByteArrayInputStream("first\r\né🙂\nlast".getBytes(UTF_8)));
        assertThat(input.readLine(), is("first"));
        assertThat(input.readLine(), is("é🙂"));
        assertThat(input.read(), is((int) 'l'));
        assertThat(input.readLine(), is("ast"));
        assertThat(input.readLine(), nullValue());
        assertThat(input.read(), is(-1));
    }

    @Test
    void testReadsRemainingBytes() throws IOException {
        var input = Console.Input.create(new ByteArrayInputStream("line\r\né🙂tail".getBytes(UTF_8)) {
            @Override
            public void close() {
                throw new AssertionError("borrowed input closed");
            }
        });
        assertThat(input.readLine(), is("line"));
        var bytes = new byte[16];
        assertThat(input.read(bytes, 2, 12), is(10));
        assertThat(new String(bytes, 2, 10, UTF_8), is("é🙂tail"));
        assertThat(input.read(bytes, 1, 0), is(0));
        assertThrows(IndexOutOfBoundsException.class, () -> input.read(bytes, -1, 1));
        try (var consumer = input.stream()) {
            assertThat(consumer.read(), is(-1));
        }
        assertThat(input.read(), is(-1));
    }

    @Test
    void testBorrowsEmptyInput() throws IOException {
        var empty = Console.Input.empty();
        assertThat(Console.Input.empty(), sameInstance(empty));
        var first = empty.stream();
        try (var second = empty.stream()) {
            first.close();
            assertThrows(IOException.class, first::read);
            assertThat(second.read(), is(-1));
        }
        assertThat(empty.read(), is(-1));
        assertThat(empty.readLine(), nullValue());
    }

    @Test
    void testUsesSelectedRenderer() {
        var bytes = new ByteArrayOutputStream();
        Console.Output.create(bytes, Ansi.plain()).render("$(red plain)");
        var styled = Console.Output.create(bytes, Ansi.ansi());
        assertThat(styled.renderText("$(blue value)"), is("\033[34mvalue\033[m"));
        styled.render("$(blue styled)");

        assertThat(bytes.toString(UTF_8), is("plain\033[34mstyled\033[m"));
    }

    @Test
    void testDefaultOutputsFollowAnsiState() {
        var bytes = new ByteArrayOutputStream();
        var output = Console.Output.create(bytes);
        var buffered = Console.Output.buffered();

        Ambient.runWith(Ambient.of(AnsiState.create(false)), () -> {
            output.render("$(red plain)");
            buffered.render("$(red plain)");
            AnsiState.enable();
            output.render("$(blue styled)");
            buffered.render("$(blue styled)");
        });

        assertThat(bytes.toString(UTF_8), is("plain\033[34mstyled\033[m"));
        assertThat(buffered.text(), is("plain\033[34mstyled\033[m"));
    }

    @Test
    void testBufferedOutput() {
        var output = Console.Output.buffered(Ansi.ansi());
        output.render("$(blue styled)");
        try (var stream = output.printStream()) {
            stream.print("é🙂");
        }
        assertThat(output.text(), is("\033[34mstyled\033[mé🙂"));

        output.reset();
        output.print("next");
        assertThat(output.text(), is("next"));
    }

    @Test
    void testFormattedRenderEscapesStringArguments() {
        var output = Console.Output.buffered(Ansi.ansi());
        String text = "$(blue literal) 100%";
        output.render("$(red %s)", text);
        output.renderLine(" %s", text);

        assertThat(output.text(), is("\033[31m" + text + "\033[m " + text + System.lineSeparator()));
    }

    @Test
    void testRendersObjects() {
        var bytes = new ByteArrayOutputStream();
        var output = Console.Output.create(bytes, Ansi.ansi());
        output.render(new StringBuilder("$(blue 100%)"));
        output.renderLine((Object) "$(red 50%)");

        assertThat(bytes.toString(UTF_8), is("\033[34m100%\033[m\033[31m50%\033[m" + System.lineSeparator()));
    }

    @Test
    void testClosesOnlyOneOutputView() throws IOException {
        var bytes = new ByteArrayOutputStream() {
            @Override
            public void close() {
                throw new AssertionError("destination closed");
            }
        };
        var output = Console.create(Console.quiet(), bytes, null).out();
        try (var first = output.outputStream(); var second = output.outputStream()) {
            first.write('a');
            first.close();
            assertThrows(IOException.class, () -> first.write('x'));
            second.write('b');
        }
        output.print("c");

        assertThat(bytes.toString(UTF_8), is("abc"));
    }

    @Test
    void testForwardedOutputFollowsBinding() {
        var parentBytes = new ByteArrayOutputStream();
        var childBytes = new ByteArrayOutputStream();
        var parent = Console.builder().output(parentBytes).build();
        var child = Console.builder().output(childBytes).build();
        var global = Console.global();

        Console.runWith(parent, () -> {
            try (var destination = PrintStreams.delegate(text -> global.out().print(text), () -> global.out().flush());
                 var stream = PrintStreams.forwarding(() -> destination)) {
                stream.print("before");
                Console.runWith(child, () -> stream.print("during"));
                stream.print("after");
            }
        });

        assertThat(parentBytes.toString(UTF_8), is("beforeafter"));
        assertThat(childBytes.toString(UTF_8), is("during"));
    }

    @Test
    void testPrintsLiteralUtf8() {
        var bytes = new ByteArrayOutputStream();
        var output = Console.Output.create(bytes, Ansi.ansi());

        output.print("$(red literal) 100% %s");
        output.println("$(bold line)");
        assertThat(output.printf(" é🙂 %s", "%s"), sameInstance(output));

        assertThat(bytes.toString(UTF_8), is("$(red literal) 100% %s$(bold line)" + System.lineSeparator() + " é🙂 %s"));
    }

    @Test
    void testRendersWithoutReformatting() {
        var bytes = new ByteArrayOutputStream();
        var output = Console.Output.create(bytes, Ansi.ansi());

        output.render("$(red 100% %s)");
        output.renderLine("$(green %s) 100%%", "%d");

        assertThat(bytes.toString(UTF_8), is("\033[31m100% %s\033[m\033[32m%d\033[m 100%" + System.lineSeparator()));
    }

    @Test
    void testWritesEachOperationOnce() {
        var destination = new ByteArrayOutputStream() {
            private int writes;

            @Override
            public synchronized void write(byte[] bytes, int offset, int length) {
                writes++;
                super.write(bytes, offset, length);
            }
        };
        var output = Console.Output.create(destination);

        output.render("one");
        output.println();
        output.renderLine("two");
        output.render("%s", "three");

        assertThat(destination.writes, is(4));
    }

    @Test
    void testPreservesStreamFailures() throws IOException {
        var failure = new IOException("destination failed");
        var output = Console.Output.create(new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw failure;
            }

            @Override
            public void flush() throws IOException {
                throw failure;
            }
        });

        assertThat(assertThrows(UncheckedIOException.class, () -> output.print("text")).getCause(), sameInstance(failure));
        assertThat(assertThrows(UncheckedIOException.class, output::flush).getCause(), sameInstance(failure));
        try (var os = output.outputStream()) {
            assertThat(assertThrows(IOException.class, () -> os.write(42)), sameInstance(failure));
            assertThat(assertThrows(IOException.class, os::close), sameInstance(failure));
        }
    }

    @Test
    void testReportsPrintStreamErrors() {
        var stream = new PrintStream(new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw new IOException("broken");
            }
        }, false, UTF_8);
        var output = Console.Output.create(stream);

        assertThrows(UncheckedIOException.class, () -> output.print("failure"));
        assertThrows(IOException.class, () -> {
            try (var os = output.outputStream()) {
                os.write(42);
            }
        });
    }

    private static final class TrackingOutputStream extends ByteArrayOutputStream {
        private int flushes;

        @Override
        public void flush() {
            flushes++;
        }
    }
}
