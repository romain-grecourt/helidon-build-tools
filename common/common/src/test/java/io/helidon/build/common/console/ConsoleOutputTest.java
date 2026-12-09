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
import java.io.InterruptedIOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.io.UncheckedIOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Modifier;
import java.util.concurrent.atomic.AtomicInteger;

import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.logging.Logger;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleOutputTest {
    @Test
    void restoringEarlierRecordersThroughRenderingAndFiltersRetainsEveryLayerOnce() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        ConsoleRecorder first = ConsoleRecorder.create();
        ConsoleRecorder second = ConsoleRecorder.create();
        ConsoleRecorder third = ConsoleRecorder.create();
        AtomicInteger innerTransforms = new AtomicInteger();
        AtomicInteger outerTransforms = new AtomicInteger();
        Console base = Console.builder().output(out).error(err).ansi(true).recorder(first).build();
        Console inner = Console.builder()
                .from(base)
                .output(base.out().lines(line -> true, line -> {
                    innerTransforms.incrementAndGet();
                    return "[" + line + "]";
                }))
                .error(base.err().lines(line -> true, line -> "{" + line + "}"))
                .recorder(second)
                .build();
        Console outer = Console.builder()
                .from(inner)
                .output(inner.out().lines(line -> !line.equals("drop"), line -> {
                    outerTransforms.incrementAndGet();
                    return "<" + line + ">";
                }))
                .error(inner.err().lines(line -> !line.equals("drop"), line -> "(" + line + ")"))
                .recorder(third)
                .build();
        StringBuilder combined = new StringBuilder();
        StringBuilder expectedOut = new StringBuilder();
        StringBuilder expectedErr = new StringBuilder();
        int index = 0;
        for (ConsoleRecorder recorder : new ConsoleRecorder[]{first, second, third}) {
            Console restored = Console.builder().from(outer).recorder(recorder).build().detach();
            restored.out().renderLine("$(red out%d) 100%%", index);
            restored.out().println("drop");
            restored.err().renderLine("$(blue err%d)", index);
            restored.err().println("drop");
            String output = "[<\033[31mout" + index + "\033[m 100%>]" + System.lineSeparator();
            String error = "{(\033[34merr" + index + "\033[m)}" + System.lineSeparator();
            expectedOut.append(output);
            expectedErr.append(error);
            combined.append(output).append(error);
            index++;
        }
        assertEquals(3, innerTransforms.get());
        assertEquals(3, outerTransforms.get());
        assertEquals(expectedOut.toString(), out.toString(UTF_8));
        assertEquals(expectedErr.toString(), err.toString(UTF_8));
        for (ConsoleRecorder recorder : new ConsoleRecorder[]{first, second, third}) {
            assertEquals(expectedOut.toString(), recorder.stdOut());
            assertEquals(expectedErr.toString(), recorder.stdErr());
            assertEquals(combined.toString(), recorder.output());
        }
    }

    @Test
    void recordedAndFilteredViewsRetainTheSourceRenderingPolicy() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        ConsoleRecorder recorder = ConsoleRecorder.create();
        ConsoleOutput literal = ConsoleOutput.create(bytes).lines(line -> true, line -> "[" + line + "]");
        recorder.attach(literal, false).renderLine("$(red literal) 100% %s");
        Console rendered = Console.builder().output(bytes).ansi(true).build();
        ConsoleOutput rich = rendered.out().lines(line -> true, line -> "<" + line + ">");
        recorder.attach(rich, true).renderLine("$(blue rich) 100% %s");
        String output = "[$(red literal) 100% %s]" + System.lineSeparator();
        String error = "<\033[34mrich\033[m 100% %s>" + System.lineSeparator();
        assertEquals(output + error, bytes.toString(UTF_8));
        assertEquals(output, recorder.stdOut());
        assertEquals(error, recorder.stdErr());
        assertEquals(output + error, recorder.output());
    }

    @Test
    void nestedBindingsKeepLiveChannelsSeparateFromCapturedViews() throws Exception {
        Console first = Console.builder().input(new StringReader("first\n"))
                .recorder(ConsoleRecorder.create()).build();
        Console second = Console.builder().input(new StringReader("second\n"))
                .recorder(ConsoleRecorder.create()).build();
        ConsoleInput input = Console.global().in();
        ConsoleOutput output = Console.global().out();
        ConsoleOutput error = Console.global().err();
        try (Console.Binding ignored = Console.bind(first)) {
            Console.Builder builder = Console.builder().input(input).output(output).error(error);
            ConsoleOutput filtered = output.lines(line -> true, line -> "[" + line + "]");
            Console detached;
            try (Console.Binding nested = Console.bind(second)) {
                assertEquals("second", input.readLine());
                output.print("live");
                error.print("live error");
                Console captured = builder.build();
                assertEquals("first", captured.in().readLine());
                captured.out().print("captured");
                captured.err().print("captured error");
                filtered.println("line");
                detached = Console.global().detach();
            }
            output.print("outer");
            error.print("outer error");
            detached.out().print(" detached");
            detached.err().print(" detached error");
        }
        assertEquals("captured[line]" + System.lineSeparator() + "outer", first.recorder().stdOut());
        assertEquals("captured errorouter error", first.recorder().stdErr());
        assertEquals("live detached", second.recorder().stdOut());
        assertEquals("live error detached error", second.recorder().stdErr());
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
                        .output(filter ? output.lines(line -> true, line -> "[" + line + "]") : output)
                        .build();
            }
            Console recorded;
            try (Console.Binding ignored = Console.bind(second)) {
                recorded = Console.builder().from(source).recorder(ConsoleRecorder.create()).build();
                recorded.out().println("value");
            }
            String expected = (filter ? "[value]" : "value") + System.lineSeparator();
            assertEquals(expected, first.recorder().output());
            assertEquals(expected, recorded.recorder().output());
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
    void channelsArePublicAbstractClassesWithControlledConstructorsAndFactories() throws Exception {
        for (Class<?> type : new Class<?>[]{ConsoleInput.class, ConsoleOutput.class, ConsoleRecorder.class}) {
            assertFalse(type.isInterface());
            assertNull(type.getEnclosingClass());
            assertTrue(Modifier.isPublic(type.getModifiers()));
            assertTrue(Modifier.isAbstract(type.getModifiers()));
            assertTrue(type.getDeclaredConstructors().length > 0);
            for (Constructor<?> constructor : type.getDeclaredConstructors()) {
                int expected = type == ConsoleRecorder.class ? Modifier.PRIVATE : 0;
                assertEquals(expected, constructor.getModifiers() & (Modifier.PUBLIC | Modifier.PROTECTED | Modifier.PRIVATE));
            }
        }
        assertEquals(ConsoleInput.class, ConsoleInput.class.getMethod("empty").getReturnType());
        assertEquals(ConsoleOutput.class, ConsoleOutput.class
                .getMethod("logging", Logger.class, Logger.Level.class).getReturnType());
        assertEquals(ConsoleRecorder.class, ConsoleRecorder.class.getMethod("create").getReturnType());
        assertEquals(ConsoleRecorder.class, ConsoleRecorder.class.getMethod("empty").getReturnType());
        assertFalse(AutoCloseable.class.isAssignableFrom(ConsoleInput.class));
        assertFalse(AutoCloseable.class.isAssignableFrom(ConsoleOutput.class));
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
        Console destination = Console.builder()
                .output(new OutputStream() {
                    @Override
                    public void write(int value) throws IOException {
                        throw broken;
                    }
                })
                .ansi(false)
                .build();
        ConsoleOutput output = ConsoleOutput.logging(Logger.create(destination, Level.INFO), Logger.Level.INFO);
        assertSame(broken, assertThrows(UncheckedIOException.class, () -> output.println("ordinary")).getCause());
        OutputStream producer = output.outputStream();
        assertSame(broken, assertThrows(IOException.class, () -> producer.write("producer\n".getBytes(UTF_8))));
        producer.close();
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
                .output(base.out().lines(line -> true, line -> "[" + line + "]"))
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
    void globalStreamsSelectOnceWhileCachedOutputContinuesForwarding() throws Exception {
        Console first = Console.builder()
                .output(new ByteArrayOutputStream())
                .recorder(ConsoleRecorder.create())
                .build();
        Console second = Console.builder()
                .output(new ByteArrayOutputStream())
                .recorder(ConsoleRecorder.create())
                .build();
        Console global = Console.global();
        ConsoleOutput cached = global.out();
        OutputStream producer;
        try (Console.Binding ignored = Console.bind(first)) {
            producer = cached.outputStream();
            cached.print("first");
        }
        try (Console.Binding ignored = Console.bind(second); OutputStream selected = producer) {
            cached.print("second");
            selected.write(" selected".getBytes(UTF_8));
        }
        assertEquals("first selected", first.recorder().output());
        assertEquals("second", second.recorder().output());
    }

    @Test
    void loggerFormatsRichTextExactlyOnce() {
        Console console = Console.builder()
                .output(new ByteArrayOutputStream())
                .ansi(false)
                .recorder(ConsoleRecorder.create())
                .build();
        Logger.create(console, Level.INFO).info("$(red %s) 100%%", "%s");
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
}
