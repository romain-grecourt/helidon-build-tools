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
package io.helidon.build.common;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OutputStreamsTest {
    @Test
    void testTextKeepsSplitCharacters() throws IOException {
        var first = new StringBuilder();
        var second = new StringBuilder();
        try (var sink = OutputStreams.text(first, second)) {
            sink.write(0xc3);
            sink.flush();
            assertThat(first.toString(), is(""));
            sink.write(0xa9);
        }
        assertThat(first.toString(), is("é"));
        assertThat(second.toString(), is("é"));
    }

    @Test
    void testTextFinalizesOnClose() throws IOException {
        var writer = new RecordingWriter();
        var sink = OutputStreams.text(writer::writeText, writer::flush);
        sink.write(0xc3);
        assertThat(writer.events, empty());
        sink.close();
        sink.close();
        sink.flush();
        assertThat(writer.events, is(List.of("�", "flush")));
        assertThrows(IOException.class, () -> sink.write('x'));
        assertThrows(IOException.class, () -> sink.write(new byte[0]));
    }

    @Test
    void testFilteredLinesPreserveCloseFailures() throws IOException {
        var writeFailure = new IOException("write");
        var flushFailure = new IOException("flush");
        var closeFailure = new IOException("close");
        var closes = new AtomicInteger();
        var destination = new PrintStream(OutputStream.nullOutputStream()) {
            @Override
            public void print(String text) {
                throw new UncheckedIOException(writeFailure);
            }

            @Override
            public void flush() {
                throw new UncheckedIOException(flushFailure);
            }

            @Override
            public void close() {
                closes.incrementAndGet();
                throw new UncheckedIOException(closeFailure);
            }
        };
        var sink = OutputStreams.filterLines(destination, line -> true, line -> line);
        sink.write(0xc3);
        var failure = assertThrows(IOException.class, sink::close);
        assertThat(failure, sameInstance(writeFailure));
        assertThat(List.of(failure.getSuppressed()), is(List.of(flushFailure, closeFailure)));
        sink.close();
        assertThat(closes.get(), is(1));
    }

    @Test
    void testCloseCleansUpOnFailure() throws Exception {
        var failure = new IllegalStateException("transform");
        var writer = new RecordingWriter();
        var sink = OutputStreams.filterLines(new PrintStream(writer, false, UTF_8), line -> true, line -> {
            throw failure;
        });
        sink.write('x');
        assertThat(assertThrows(IllegalStateException.class, sink::close), sameInstance(failure));
        sink.close();
        assertThat(writer.events.get(0), is("flush"));
        assertThat(writer.events.stream().filter("close"::equals).count(), is(1L));
    }

    @Test
    void testTextReportsPrintStreamErrors() throws IOException {
        var writer = new FailingWriter();
        writer.writeFailure = new IOException("write");
        var sink = OutputStreams.text(new PrintStream(writer, false, UTF_8));
        assertThrows(IOException.class, () -> sink.write("text".getBytes(UTF_8)));
        assertBorrowedCloseFailure(sink, writer);
    }

    @Test
    void testLinesUnwrapIoFailure() throws IOException {
        var failure = new IOException("write");
        try (var sink = OutputStreams.lines(UTF_8, (line, terminator) -> {
            throw new UncheckedIOException(failure);
        })) {
            assertThat(assertThrows(IOException.class, () -> sink.write("line\n".getBytes(UTF_8))), sameInstance(failure));
        }
    }

    @Test
    void testFiltersAndTransformsLines() throws IOException {
        var destination = new ByteArrayOutputStream();
        var printStream = new PrintStream(destination, false, UTF_8);
        try (var stream = OutputStreams.filterLines(printStream, line -> !line.equals("drop"), line -> "[" + line + "]")) {
            stream.write("keep\r\ndrop\nlast".getBytes(UTF_8));
            stream.flush();
            assertThat(destination.toString(UTF_8), is("[keep]\r\n"));
        }
        assertThat(destination.toString(UTF_8), is("[keep]\r\n[last]"));
    }

    @Test
    void testForwardingUsesBorrowedDestination() throws IOException {
        var source = "bytes".getBytes(UTF_8);
        try (var first = new RecordingWriter(); var second = new RecordingWriter()) {
            var destination = new AtomicReference<>(first);
            var stream = OutputStreams.forwarding(destination::get);
            try (stream) {
                stream.write(source, 1, 3);
                assertThat(first.bytes, sameInstance(source));
                assertThat(first.offset, is(1));
                destination.set(second);
                stream.write('y');
                stream.flush();
                destination.set(first);
            }
            stream.close();
            stream.flush();
            assertThrows(IOException.class, () -> stream.write('x'));
            assertThrows(IndexOutOfBoundsException.class, () -> stream.write(source, -1, 1));
            second.write('z');
            assertThat(first.events, is(List.of("yte", "flush")));
            assertThat(second.events, is(List.of("y", "flush", "z")));
        }
    }

    @Test
    void testBorrowersSharePendingData() throws Exception {
        var writer = new RecordingWriter();
        var destination = OutputStreams.lines(UTF_8, writer::writeLine);
        var first = OutputStreams.borrowed(destination);
        var second = OutputStreams.borrowed(destination);
        first.write(0xc3);
        first.close();
        assertThrows(IOException.class, () -> first.write('x'));
        second.write(0xa9);
        second.write('\r');
        second.close();
        assertThat(writer.events, empty());
        destination.write('\n');
        destination.write('x');
        assertThat(writer.events, is(List.of("é\r\n")));
        destination.close();
        assertThat(writer.events, is(List.of("é\r\n", "x")));
    }

    @Test
    void testBorrowedPrintStreamLeavesDestinationOpen() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var destination = new PrintStream(bytes, false, UTF_8)) {
            try (var stream = OutputStreams.borrowed(destination)) {
                stream.write("é🙂".getBytes(UTF_8));
            }
            destination.print(" open");
        }
        assertThat(bytes.toString(UTF_8), is("é🙂 open"));
    }

    @Test
    void testBorrowedPrintStreamReportsWriteFailure() throws IOException {
        var writer = new FailingWriter();
        writer.writeFailure = new IOException("write");
        var sink = OutputStreams.borrowed(new PrintStream(writer, false, UTF_8));
        assertThrows(IOException.class, () -> sink.write('x'));
        assertBorrowedCloseFailure(sink, writer);
    }

    @Test
    void testBorrowedPrintStreamReportsFlushFailure() throws IOException {
        var writer = new FailingWriter();
        writer.flushFailure = new IOException("flush");
        var sink = OutputStreams.borrowed(new PrintStream(writer, false, UTF_8));
        assertThrows(IOException.class, sink::flush);
        assertBorrowedCloseFailure(sink, writer);
    }

    @Test
    void testUncheckedClosesOnWriteFailure() {
        var writer = new FailingWriter();
        writer.writeFailure = new IOException("write");
        writer.closeFailure = new IOException("close");
        var sink = OutputStreams.unchecked(writer);
        var failure = assertThrows(UncheckedIOException.class, () -> sink.write('x'));
        assertUncheckedCleanup(failure, writer.writeFailure, writer);
    }

    @Test
    void testUncheckedClosesOnFlushFailure() {
        var writer = new FailingWriter();
        writer.flushFailure = new IOException("flush");
        writer.closeFailure = new IOException("close");
        var sink = OutputStreams.unchecked(writer);
        var failure = assertThrows(UncheckedIOException.class, sink::flush);
        assertUncheckedCleanup(failure, writer.flushFailure, writer);
    }

    @Test
    void testKeepsLinesAcrossByteSplits() throws Exception {
        var bytes = "\né🙂\r\n\rfirst\rsecond\nlast".getBytes(UTF_8);
        var expected = List.of(
                List.of("", "\n"),
                List.of("é🙂", "\r\n"),
                List.of("", "\r"),
                List.of("first", "\r"),
                List.of("second", "\n"),
                List.of("last", ""));
        for (var split = 0; split <= bytes.length; split++) {
            var lines = new ArrayList<List<String>>();
            try (var sink = sink(lines)) {
                sink.write(bytes, 0, split);
                sink.flush();
                sink.write(bytes, split, bytes.length - split);
            }
            assertThat("split at byte " + split, lines, is(expected));
        }
    }

    @Test
    void testFlushKeepsIncompleteData() throws Exception {
        var lines = new ArrayList<List<String>>();
        var sink = sink(lines);
        var bytes = "é🙂".getBytes(UTF_8);
        sink.write(bytes, 0, 1);
        sink.flush();
        assertThat(lines, empty());
        sink.write(bytes, 1, bytes.length - 1);
        sink.write('\r');
        sink.flush();
        assertThat(lines, empty());
        sink.write('\n');
        assertThat(lines, is(List.of(List.of("é🙂", "\r\n"))));
        sink.close();
        assertThat(lines.size(), is(1));
    }

    @Test
    void testCloseDeliversFinalLine() throws IOException {
        assertFinalLine("");
        assertFinalLine("\r");
        assertFinalLine("\n");
        assertFinalLine("\r\n");
    }

    @Test
    void testEmptyInputProducesNoLine() throws Exception {
        var lines = new ArrayList<List<String>>();
        var sink = sink(lines);
        sink.write(new byte[0]);
        sink.flush();
        sink.close();
        assertThat(lines, empty());
    }

    @Test
    void testKeepsConsecutiveEmptyLines() throws Exception {
        var lines = new ArrayList<List<String>>();
        var sink = sink(lines);
        sink.write("\r\r\n\n\r".getBytes(UTF_8));
        sink.close();
        assertThat(lines, is(List.of(List.of("", "\r"), List.of("", "\r\n"), List.of("", "\n"), List.of("", "\r"))));
    }

    @Test
    void testDecodesLargeLines() throws Exception {
        var text = "é🙂".repeat(5000);
        var lines = new ArrayList<List<String>>();
        var sink = sink(lines);
        sink.write((text + "\r\nlast").getBytes(UTF_8));
        sink.close();
        assertThat(lines, is(List.of(List.of(text, "\r\n"), List.of("last", ""))));
    }

    @Test
    void testCloseReplacesIncompleteUtf8() throws Exception {
        var lines = new ArrayList<List<String>>();
        var sink = sink(lines);
        sink.write("prefix ".getBytes(UTF_8));
        sink.write(0xc3);
        sink.flush();
        assertThat(lines, empty());
        sink.close();
        assertThat(lines, is(List.of(List.of("prefix �", ""))));
    }

    private static void assertBorrowedCloseFailure(OutputStream sink, FailingWriter writer) throws IOException {
        assertThrows(IOException.class, sink::close);
        sink.close();
        assertThat(writer.closes, is(0));
    }

    private static void assertUncheckedCleanup(UncheckedIOException failure, IOException primary, FailingWriter writer) {
        assertThat(failure.getCause(), sameInstance(primary));
        assertThat(failure.getSuppressed().length, is(1));
        assertThat(failure.getSuppressed()[0].getCause(), sameInstance(writer.closeFailure));
        assertThat(writer.closes, is(1));
    }

    private static void assertFinalLine(String ending) throws IOException {
        var lines = new ArrayList<List<String>>();
        try (var sink = sink(lines)) {
            sink.write(("text" + ending).getBytes(UTF_8));
            sink.flush();
        }
        assertThat(lines, is(List.of(List.of("text", ending))));
    }

    private static OutputStream sink(List<List<String>> lines) {
        return OutputStreams.lines(UTF_8, (line, terminator) -> lines.add(List.of(line, terminator)));
    }

    private static final class RecordingWriter extends OutputStream {
        private final List<String> events = new ArrayList<>();
        private byte[] bytes;
        private int offset;

        @Override
        public void write(int value) {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            this.bytes = bytes;
            this.offset = offset;
            writeText(new String(bytes, offset, length, UTF_8));
        }

        void writeText(String text) {
            events.add(text);
        }

        void writeLine(String line, String terminator) {
            writeText(line + terminator);
        }

        @Override
        public void flush() {
            events.add("flush");
        }

        @Override
        public void close() {
            events.add("close");
        }
    }

    private static final class FailingWriter extends OutputStream {
        private IOException writeFailure;
        private IOException flushFailure;
        private IOException closeFailure;
        private int closes;

        @Override
        public void write(int value) throws IOException {
            fail(writeFailure);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            fail(writeFailure);
        }

        @Override
        public void flush() throws IOException {
            fail(flushFailure);
        }

        @Override
        public void close() throws IOException {
            closes++;
            fail(closeFailure);
        }

        static void fail(IOException failure) throws IOException {
            if (failure != null) {
                throw failure;
            }
        }
    }
}
