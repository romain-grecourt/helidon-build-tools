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
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.util.function.Function;
import java.util.function.Predicate;

import io.helidon.build.common.InputStreams;
import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleOutputTest {
    @Test
    void publicFactoryRendersPlainAndAConsoleCanDecorateItWithAnsi() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleOutput output = ConsoleOutput.create(bytes);
        output.renderLine("$(red plain) 100% %s");
        Console console = Console.builder().output(output).ansi(true).recorder(ConsoleRecorder.create()).build();
        console.out().renderLine("$(blue rich) 100% %s");
        console.out().print("$(blue literal)");
        String plain = "plain 100% %s" + System.lineSeparator();
        String rich = "\033[34mrich\033[m 100% %s" + System.lineSeparator() + "$(blue literal)";
        assertEquals(plain + rich, bytes.toString(UTF_8));
        assertEquals(rich, console.recorder().stdOut());
        assertFalse(output.ansi());
        assertTrue(console.out().ansi());
    }

    @Test
    void nestedBindingsKeepTheChannelsSelectedByEachAccessor() throws Exception {
        Console first = Console.builder().input(ConsoleInput.create(InputStreams.utf8(new StringReader("first\n"))))
                .recorder(ConsoleRecorder.create()).build();
        Console second = Console.builder().input(ConsoleInput.create(InputStreams.utf8(new StringReader("second\n"))))
                .recorder(ConsoleRecorder.create()).build();
        try (Console.Binding outer = Console.bind(first)) {
            ConsoleInput input = Console.global().in();
            ConsoleOutput output = Console.global().out();
            ConsoleOutput error = Console.global().err();
            try (Console.Binding inner = Console.bind(second)) {
                assertEquals("first", input.readLine());
                output.print("first output");
                error.print("first error");
                assertEquals("second", Console.global().in().readLine());
                Console.global().out().print("second output");
                Console.global().err().print("second error");
            }
        }
        assertEquals("first output", first.recorder().stdOut());
        assertEquals("first error", first.recorder().stdErr());
        assertEquals("second output", second.recorder().stdOut());
        assertEquals("second error", second.recorder().stdErr());
    }

    @Test
    void addingRecordingRetainsCapturedStreamDestinationsAndLineTransformations() {
        for (boolean filter : new boolean[]{false, true}) {
            Console first = Console.builder().recorder(ConsoleRecorder.create()).build();
            Console second = Console.builder().recorder(ConsoleRecorder.create()).build();
            Console source;
            try (Console.Binding ignored = Console.bind(first)) {
                ConsoleOutput output = streamAdapter(Console.global().out());
                source = Console.builder()
                        .output(filter ? lineOutput(output, line -> true, line -> "[" + line + "]") : output)
                        .build();
            }
            Console recorded;
            try (Console.Binding ignored = Console.bind(second)) {
                recorded = Console.builder().from(source).recorder(ConsoleRecorder.create()).build();
                recorded.out().println("value");
            }
            String expected = (filter ? "[value]" : "value") + System.lineSeparator();
            assertEquals(expected, first.recorder().output());
            assertEquals("value" + System.lineSeparator(), recorded.recorder().output());
            assertEquals("", second.recorder().output());
        }
    }

    @Test
    void renderingViewsAndBorrowersShareOneFixedDestination() throws Exception {
        StringBuilder lines = new StringBuilder();
        ConsoleOutput output = ConsoleOutput.create(
                OutputStreams.lines((line, terminator) -> lines.append(line).append(terminator)));
        Console.Builder builder = Console.builder().output(output);
        Console first = builder.build();
        Console second = builder.ansi(true).build();
        first.out().print("part");
        second.out().render("$(blue ial)");
        output.println();
        String prefix = "part\033[34mial\033[m" + System.lineSeparator();
        assertEquals(prefix, lines.toString());
        OutputStream one = first.out().outputStream();
        try (OutputStream two = second.out().outputStream()) {
            assertNotSame(one, two);
            one.write(0xc3);
            one.close();
            assertThrows(IOException.class, () -> one.write('x'));
            two.write(0xa9);
            two.write("tail".getBytes(UTF_8));
        }
        assertEquals(prefix, lines.toString());
        output.println();
        assertEquals(prefix + "étail" + System.lineSeparator(), lines.toString());
    }

    @Test
    void channelFactoriesArePublicAndTheirInstancesAreBorrowedViews() throws Exception {
        assertEquals(ConsoleInput.class, ConsoleInput.class.getMethod("create", InputStream.class).getReturnType());
        assertEquals(ConsoleInput.class, ConsoleInput.class.getMethod("empty").getReturnType());
        assertEquals(ConsoleOutput.class, ConsoleOutput.class.getMethod("create", OutputStream.class).getReturnType());
        assertEquals(ConsoleRecorder.class, ConsoleRecorder.class.getMethod("create").getReturnType());
        assertEquals(ConsoleRecorder.class, ConsoleRecorder.class.getMethod("empty").getReturnType());
        for (Class<?> type : new Class<?>[]{ConsoleInput.class, ConsoleOutput.class}) {
            assertFalse(AutoCloseable.class.isAssignableFrom(type));
            assertEquals(0, type.getConstructors().length);
        }
        assertFalse(OutputStream.class.isAssignableFrom(ConsoleOutput.class));
    }

    @Test
    void repeatedBuildsOpenFreshBorrowedProducersForBothChannels() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream() {
            @Override
            public void close() {
                throw new AssertionError("borrowed destination was closed");
            }
        };
        Console.Builder builder = Console.builder()
                .output(bytes)
                .error(bytes);
        Console first = builder.build();
        Console second = builder.build();
        for (ConsoleOutput[] channels : new ConsoleOutput[][]{{first.out(), second.out()}, {first.err(), second.err()}}) {
            OutputStream closed = channels[0].outputStream();
            try (OutputStream open = channels[1].outputStream()) {
                assertNotSame(closed, open);
                closed.write('a');
                closed.close();
                closed.close();
                assertThrows(IOException.class, () -> closed.write('x'));
                open.write('b');
                channels[0].print("c");
                channels[1].print("d");
            }
        }
        assertEquals("abcdabcd", bytes.toString(UTF_8));
    }

    @Test
    void ordinaryPrintingIsLiteralAndUsesUtf8() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleOutput output = Console.builder()
                .output(bytes)
                .ansi(true)
                .build().out();
        output.print("$(red literal) 100% %s");
        output.println("$(bold line)");
        output.println();
        assertSame(output, output.printf("$(blue %s) %d é🙂", "%s", 42));
        assertEquals("$(red literal) 100% %s$(bold line)" + System.lineSeparator() + System.lineSeparator()
                + "$(blue %s) 42 é🙂", bytes.toString(UTF_8));
    }

    @Test
    void renderingFormatsOnceAndSingleStringsKeepPercentSigns() {
        for (boolean ansi : new boolean[]{false, true}) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ConsoleOutput output = Console.builder()
                    .output(bytes)
                    .ansi(ansi)
                    .build().out();
            output.render("$(red 100% %s)");
            output.renderLine("$(bold 50% %d)");
            output.render("$(%s %s)", "blue", "%s");
            output.renderLine("$(%s %s) 100%%", "green", "%d");
            output.renderLine("already\n");
            String expected = ansi ? "\033[31m100% %s\033[m\033[1m50% %d\033[m" + System.lineSeparator()
                    + "\033[34m%s\033[m\033[32m%d\033[m 100%" : "100% %s50% %d" + System.lineSeparator() + "%s%d 100%";
            assertEquals(expected + System.lineSeparator() + "already\n" + System.lineSeparator(), bytes.toString(UTF_8));
        }
    }

    @Test
    void ordinaryErrorsAreUncheckedAndProducerErrorsRemainChecked() throws Exception {
        IOException broken = new IOException("destination failed");
        Console console = Console.builder()
                .output(new OutputStream() {
                    @Override
                    public void write(int value) throws IOException {
                        throw broken;
                    }

                    @Override
                    public void flush() throws IOException {
                        throw broken;
                    }
                })
                .build();
        ConsoleOutput output = console.out();
        assertSame(broken, assertThrows(UncheckedIOException.class, () -> output.print("literal")).getCause());
        assertThrows(UncheckedIOException.class, output::println);
        assertThrows(UncheckedIOException.class, () -> output.println("line"));
        assertThrows(UncheckedIOException.class, () -> output.printf("%s", "value"));
        assertThrows(UncheckedIOException.class, () -> output.render("$(red rich)"));
        assertThrows(UncheckedIOException.class, () -> output.renderLine("$(red rich)"));
        assertThrows(UncheckedIOException.class, output::flush);
        OutputStream producer = output.outputStream();
        assertSame(broken, assertThrows(IOException.class, () -> producer.write(42)));
        assertSame(broken, assertThrows(IOException.class, producer::flush));
        assertSame(broken, assertThrows(IOException.class, producer::close));
        Console derived = Console.builder()
                .from(console)
                .output(output)
                .build();
        assertThrows(UncheckedIOException.class, () -> derived.out().print("failure"));
    }

    @Test
    void borrowedPrintStreamFailuresPropagateThroughViewsAndProducers() {
        PrintStream stream = new PrintStream(new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw new IOException("broken");
            }
        }, false, UTF_8);
        Console console = Console.builder()
                .output(stream)
                .build();
        assertThrows(UncheckedIOException.class, () -> console.out().print("failure"));
        assertThrows(UncheckedIOException.class, console.out()::flush);
        OutputStream producer = console.out().outputStream();
        assertThrows(IOException.class, () -> producer.write(42));
        assertThrows(IOException.class, producer::close);
    }

    @Test
    void loggingProducersConvertDestinationFailuresToCheckedIOException() throws Exception {
        IOException broken = new IOException("logging destination failed");
        Console destination = Console.builder().output(new OutputStream() {
            @Override
            public void write(int value) throws IOException {
                throw broken;
            }
        }).build();
        Logger direct = Logger.create(destination.out().printStream(), destination.err().printStream(), Level.INFO);
        try (OutputStream adapter = OutputStreams.lines((line, terminator) -> direct.info("%s", line))) {
            ConsoleOutput output = ConsoleOutput.create(adapter);
            assertSame(broken, assertThrows(UncheckedIOException.class, () -> output.println("ordinary")).getCause());
        }
        Logger borrowed = Logger.create(destination.out().printStream(), destination.err().printStream(), Level.INFO);
        try (OutputStream adapter = OutputStreams.lines((line, terminator) -> borrowed.info("%s", line));
             OutputStream producer = ConsoleOutput.create(adapter).outputStream()) {
            assertSame(broken, assertThrows(IOException.class, () -> producer.write("producer\n".getBytes(UTF_8))));
        }
    }

    @Test
    void borrowedTextBridgesRetainCheckedProducerFailures() {
        IOException broken = new IOException("text bridge failed");
        Console console = Console.builder()
                .output(OutputStreams.text(text -> {
                    throw new UncheckedIOException(broken);
                }, () -> {
                    throw new UncheckedIOException(broken);
                }, () -> { }))
                .build();
        OutputStream producer = console.out().outputStream();
        assertSame(broken, assertThrows(IOException.class, () -> producer.write(42)));
        assertSame(broken, assertThrows(IOException.class, producer::flush));
        assertSame(broken, assertThrows(IOException.class, producer::close));
    }

    @Test
    void interruptedWritesPreserveTheirIOExceptionCause() {
        InterruptedIOException interrupted = new InterruptedIOException("interrupted");
        Console console = Console.builder()
                .output(new OutputStream() {
                    @Override
                    public void write(int value) throws IOException {
                        throw interrupted;
                    }
                })
                .build();
        assertSame(interrupted, assertThrows(UncheckedIOException.class, () -> console.out().print("value")).getCause());
        assertSame(interrupted, assertThrows(IOException.class, () -> console.out().outputStream().write(42)));
    }

    @Test
    void borrowerCloseRetainsSharedUtf8AndPartialLines() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Console base = Console.builder()
                .output(bytes)
                .build();
        Console console = Console.builder()
                .from(base)
                .output(lineOutput(base.out(), line -> true, line -> "[" + line + "]"))
                .build();
        byte[] emoji = "🙂".getBytes(UTF_8);
        console.out().print("é");
        console.out().flush();
        assertEquals("", bytes.toString(UTF_8));
        try (OutputStream first = console.out().outputStream(); OutputStream second = console.out().outputStream()) {
            first.write(emoji, 0, 2);
            first.close();
            assertThrows(IOException.class, () -> first.write('x'));
            second.write(emoji, 2, 2);
            second.write("tail".getBytes(UTF_8));
            second.flush();
            assertEquals("", bytes.toString(UTF_8));
        }
        assertEquals("", bytes.toString(UTF_8));
        console.out().println();
        assertEquals("[é🙂tail]" + System.lineSeparator(), bytes.toString(UTF_8));
        console.out().println("usable");
        assertTrue(bytes.toString(UTF_8).endsWith("[usable]" + System.lineSeparator()));
    }

    @Test
    void globalStreamsAndCachedChannelsKeepTheirSelectedDestinations() throws Exception {
        Console first = Console.builder()
                .output(new ByteArrayOutputStream())
                .recorder(ConsoleRecorder.create())
                .build();
        Console second = Console.builder()
                .output(new ByteArrayOutputStream())
                .recorder(ConsoleRecorder.create())
                .build();
        Console global = Console.global();
        ConsoleOutput cached;
        OutputStream producer;
        try (Console.Binding ignored = Console.bind(first)) {
            cached = global.out();
            producer = cached.outputStream();
            cached.print("first");
        }
        try (Console.Binding ignored = Console.bind(second); OutputStream selected = producer) {
            cached.print(" cached");
            global.out().print("second");
            selected.write(" selected".getBytes(UTF_8));
        }
        assertEquals("first cached selected", first.recorder().output());
        assertEquals("second", second.recorder().output());
    }

    @Test
    void loggerFormatsRichTextExactlyOnce() {
        Console console = Console.builder()
                .output(new ByteArrayOutputStream())
                .ansi(false)
                .recorder(ConsoleRecorder.create())
                .build();
        Logger.create(console.out().printStream(), console.err().printStream(), Level.INFO, console.ansi())
                .info("$(red %s) 100%%", "%s");
        assertEquals("%s 100%" + System.lineSeparator(), console.recorder().output());
    }

    @Test
    void streamAdaptersSupplyBorrowedDestinationsAndIndependentProducers() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleOutput output = streamAdapter(Console.builder()
                .output(bytes)
                .build().out());
        Console console = Console.builder()
                .output(output)
                .build();
        try (OutputStream producer = console.out().outputStream()) {
            producer.write("producer".getBytes(UTF_8));
        }
        output.print(" persistent");
        assertEquals("producer persistent", bytes.toString(UTF_8));
    }

    @Test
    void streamAdaptersCaptureGlobalDestinationsWhenAdapted() throws Exception {
        Console first = Console.builder()
                .output(new ByteArrayOutputStream())
                .recorder(ConsoleRecorder.create())
                .build();
        Console second = Console.builder()
                .output(new ByteArrayOutputStream())
                .recorder(ConsoleRecorder.create())
                .build();
        OutputStream producer;
        Console console;
        try (Console.Binding ignored = Console.bind(first)) {
            console = Console.builder()
                    .output(streamAdapter(Console.global().out()))
                    .build();
            producer = console.out().outputStream();
        }
        try (Console.Binding ignored = Console.bind(second); OutputStream selected = producer) {
            selected.write("first".getBytes(UTF_8));
            console.out().print(" direct");
            try (OutputStream another = console.out().outputStream()) {
                another.write(" another".getBytes(UTF_8));
            }
        }
        assertEquals("first direct another", first.recorder().output());
        assertEquals("", second.recorder().output());
    }

    private static ConsoleOutput streamAdapter(ConsoleOutput destination) {
        return Console.builder().output(destination.outputStream()).build().out();
    }

    private static ConsoleOutput lineOutput(ConsoleOutput source, Predicate<String> filter, Function<String, String> transform) {
        return ConsoleOutput.rendering(ConsoleOutput.create(OutputStreams.lines(source.outputStream(), filter, transform)),
                source::ansi);
    }
}
