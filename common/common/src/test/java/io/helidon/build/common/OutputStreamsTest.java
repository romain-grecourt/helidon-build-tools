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
        assertCloseFinalizes(OutputStreams.text(writer::writeText, writer::flush, writer::close), writer.events);
    }

    @Test
    void testLinesFinalizeOnClose() throws IOException {
        var writer = new RecordingWriter();
        assertCloseFinalizes(OutputStreams.lines(writer::writeLine, writer::flush, writer::close), writer.events);
    }

    @Test
    void testTextPreservesCloseFailures() throws IOException {
        var writer = closeFailures();
        assertCloseFailures(OutputStreams.text(writer::writeText, writer::flush, writer::close), writer);
    }

    @Test
    void testLinesPreserveCloseFailures() throws IOException {
        var writer = closeFailures();
        assertCloseFailures(OutputStreams.lines(writer::writeLine, writer::flush, writer::close), writer);
    }

    @Test
    void testCloseCleansUpOnFailure() throws Exception {
        var failure = new IllegalStateException("callback");
        var writer = new RecordingWriter();
        var sink = OutputStreams.lines((line, terminator) -> {
            throw failure;
        }, writer::flush, writer::close);
        sink.write('x');
        assertThat(assertThrows(IllegalStateException.class, sink::close), sameInstance(failure));
        assertThat(writer.events, is(List.of("flush", "close")));
        sink.close();
    }

    @Test
    void testTextExposesIoFailure() throws IOException {
        var failure = new IOException("write");
        var writer = new FailingWriter();
        writer.writeFailure = failure;
        try (var sink = OutputStreams.text(writer::writeText)) {
            assertThat(assertThrows(IOException.class, () -> sink.write("text".getBytes(UTF_8))), sameInstance(failure));
        }
    }

    @Test
    void testLinesUnwrapIoFailure() throws IOException {
        var failure = new IOException("write");
        try (var sink = OutputStreams.lines((line, terminator) -> {
            throw new UncheckedIOException(failure);
        })) {
            assertThat(assertThrows(IOException.class, () -> sink.write("line\n".getBytes(UTF_8))), sameInstance(failure));
        }
    }

    @Test
    void testFiltersAndTransformsLines() throws IOException {
        var destination = new ByteArrayOutputStream();
        try (var stream = OutputStreams.lines(destination, line -> !line.equals("drop"), line -> "[" + line + "]")) {
            stream.write("keep\r\ndrop\nlast".getBytes(UTF_8));
            stream.flush();
            assertThat(destination.toString(UTF_8), is("[keep]\r\n"));
        }
        assertThat(destination.toString(UTF_8), is("[keep]\r\n[last]"));
    }

    @Test
    void testDelegatesRangeAndLifecycle() throws Exception {
        var source = "bytes".getBytes(UTF_8);
        var writer = new RecordingWriter();
        var sink = OutputStreams.delegate(writer, writer::flush, writer::close);
        sink.write(source, 1, 3);
        assertThat(writer.bytes, sameInstance(source));
        assertThat(writer.offset, is(1));
        sink.write('!');
        sink.flush();
        sink.close();
        sink.close();
        assertThat(writer.events, is(List.of("yte", "!", "flush", "close")));
        assertThrows(IOException.class, () -> sink.write('x'));
        assertThrows(IndexOutOfBoundsException.class, () -> sink.write(source, -1, 1));
    }

    @Test
    void testForwardingUsesBorrowedDestination() throws IOException {
        var firstWriter = new RecordingWriter();
        var secondWriter = new RecordingWriter();
        try (var first = OutputStreams.delegate(firstWriter, firstWriter::flush, firstWriter::close);
             var second = OutputStreams.delegate(secondWriter, secondWriter::flush, secondWriter::close)) {
            var destination = new AtomicReference<>(first);
            try (var stream = OutputStreams.forwarding(destination::get)) {
                stream.write('x');
                destination.set(second);
                stream.write('y');
                stream.flush();
            }
            second.write('z');
            assertThat(firstWriter.events, is(List.of("x")));
            assertThat(secondWriter.events, is(List.of("y", "flush", "flush", "z")));
        }
    }

    @Test
    void testBorrowersSharePendingData() throws Exception {
        var writer = new RecordingWriter();
        var destination = OutputStreams.lines(writer::writeLine, () -> { }, writer::close);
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
        assertThat(writer.events, is(List.of("é\r\n", "x", "close")));
    }

    @Test
    void testCheckedWritesBytes() throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var checked = checked(bytes)) {
            checked.write("é🙂".getBytes(UTF_8));
        }
        assertThat(bytes.toString(UTF_8), is("é🙂"));
    }

    @Test
    void testCheckedReportsWriteFailure() throws IOException {
        var writer = new FailingWriter();
        writer.writeFailure = new IOException("write");
        var sink = checked(writer.stream());
        assertThrows(IOException.class, () -> sink.write('x'));
        assertCheckedCloseFailure(sink, writer);
    }

    @Test
    void testCheckedReportsFlushFailure() throws IOException {
        var writer = new FailingWriter();
        writer.flushFailure = new IOException("flush");
        var sink = checked(writer.stream());
        assertThrows(IOException.class, sink::flush);
        assertCheckedCloseFailure(sink, writer);
    }

    @Test
    void testCheckedReportsCloseFailure() throws IOException {
        var writer = new FailingWriter();
        writer.closeFailure = new IOException("close");
        assertCheckedCloseFailure(checked(writer.stream()), writer);
    }

    @Test
    void testUncheckedClosesOnWriteFailure() {
        var writer = new FailingWriter();
        writer.writeFailure = new IOException("write");
        writer.closeFailure = new IOException("close");
        var sink = OutputStreams.unchecked(writer.stream());
        var failure = assertThrows(UncheckedIOException.class, () -> sink.write('x'));
        assertUncheckedCleanup(failure, writer.writeFailure, writer);
    }

    @Test
    void testUncheckedClosesOnFlushFailure() {
        var writer = new FailingWriter();
        writer.flushFailure = new IOException("flush");
        writer.closeFailure = new IOException("close");
        var sink = OutputStreams.unchecked(writer.stream());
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

    private static void assertCloseFinalizes(OutputStream sink, List<String> events) throws IOException {
        sink.write(0xc3);
        sink.close();
        sink.close();
        sink.flush();
        assertThat(events, is(List.of("�", "flush", "close")));
        assertThrows(IOException.class, () -> sink.write('x'));
        assertThrows(IOException.class, () -> sink.write(new byte[0]));
    }

    private static void assertCloseFailures(OutputStream sink, FailingWriter writer) throws IOException {
        sink.write(0xc3);
        var failure = assertThrows(IOException.class, sink::close);
        assertThat(failure, sameInstance(writer.writeFailure));
        assertThat(List.of(failure.getSuppressed()), is(List.of(writer.flushFailure, writer.closeFailure)));
        sink.close();
        assertThat(writer.closes, is(1));
    }

    private static FailingWriter closeFailures() {
        var writer = new FailingWriter();
        writer.writeFailure = new IOException("write");
        writer.flushFailure = new IOException("flush");
        writer.closeFailure = new IOException("close");
        return writer;
    }

    private static OutputStream checked(OutputStream destination) {
        return OutputStreams.checked(new PrintStream(destination, false, UTF_8));
    }

    private static void assertCheckedCloseFailure(OutputStream sink, FailingWriter writer) throws IOException {
        assertThrows(IOException.class, sink::close);
        sink.close();
        assertThat(writer.closes, is(1));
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
        return OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
    }

    private static final class RecordingWriter implements OutputStreams.ByteWriter {
        private final List<String> events = new ArrayList<>();
        private byte[] bytes;
        private int offset;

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

        void flush() {
            events.add("flush");
        }

        void close() {
            events.add("close");
        }
    }

    private static final class FailingWriter implements OutputStreams.ByteWriter {
        private IOException writeFailure;
        private IOException flushFailure;
        private IOException closeFailure;
        private int closes;

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            fail(writeFailure);
        }

        OutputStream stream() {
            return OutputStreams.delegate(this, this::flush, this::close);
        }

        void writeText(String text) throws IOException {
            fail(writeFailure);
        }

        void writeLine(String line, String terminator) throws IOException {
            fail(writeFailure);
        }

        void flush() throws IOException {
            fail(flushFailure);
        }

        void close() throws IOException {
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
