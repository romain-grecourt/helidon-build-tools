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

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OutputStreamsTest {
    @Test
    void callbacksCanWriteToTheSameAdapter() throws Exception {
        for (boolean lines : new boolean[]{false, true}) {
            List<String> events = new ArrayList<>();
            OutputStream[] sink = new OutputStream[1];
            Unchecked.CheckedConsumer<String, IOException> write = text -> {
                events.add(text);
                if (text.equals("done\n")) {
                    sink[0].write("callback\n".getBytes(UTF_8));
                }
            };
            sink[0] = lines ? OutputStreams.lines((line, terminator) -> write.accept(line + terminator))
                    : OutputStreams.text(write);
            sink[0].write("done\n".getBytes(UTF_8));
            sink[0].close();
            assertEquals(List.of("done\n", "callback\n"), events);
        }
    }

    @Test
    void textDecodesAcrossEveryByteBoundaryAndFlushRetainsIncompleteCharacters() throws Exception {
        String text = "é🙂text".repeat(2500);
        byte[] bytes = text.getBytes(UTF_8);
        for (int split : new int[]{0, 1, 2, 3, 4, 5, 8191, 8192, bytes.length}) {
            StringBuilder result = new StringBuilder();
            try (OutputStream sink = OutputStreams.text(result::append)) {
                sink.write(bytes, 0, split);
                sink.flush();
                sink.write(bytes, split, bytes.length - split);
            }
            assertEquals(text, result.toString());
        }
        StringBuilder result = new StringBuilder();
        try (OutputStream sink = OutputStreams.text(result::append)) {
            for (byte value : "é🙂".getBytes(UTF_8)) {
                sink.write(value);
                sink.flush();
            }
            assertEquals("é🙂", result.toString());
            sink.write(0xc3);
            sink.flush();
            assertEquals("é🙂", result.toString());
        }
        assertEquals("é🙂�", result.toString());
    }

    @Test
    void closingFinalizesThenFlushesAndCleansUpOnce() throws Exception {
        for (boolean lines : new boolean[]{false, true}) {
            List<String> events = new ArrayList<>();
            OutputStream sink = lines
                    ? OutputStreams.lines((line, terminator) -> events.add(line + terminator),
                            () -> events.add("flush"), () -> events.add("close"))
                    : OutputStreams.text(events::add, () -> events.add("flush"), () -> events.add("close"));
            sink.write(0xc3);
            sink.close();
            sink.close();
            sink.flush();
            assertEquals(List.of("�", "flush", "close"), events);
            assertThrows(IOException.class, () -> sink.write('x'));
            assertThrows(IOException.class, () -> sink.write(new byte[0]));
        }
    }

    @Test
    void closeFailuresPreservePrimaryAndSuppressedFailuresAndAlwaysCleanUp() throws Exception {
        for (boolean lines : new boolean[]{false, true}) {
            IOException write = new IOException("write failed");
            IOException flush = new IOException("flush failed");
            IOException close = new IOException("close failed");
            AtomicInteger closes = new AtomicInteger();
            OutputStream sink = lines
                    ? OutputStreams.lines((line, terminator) -> { throw write; },
                            () -> { throw flush; }, () -> { closes.incrementAndGet(); throw close; })
                    : OutputStreams.text(text -> { throw write; },
                            () -> { throw flush; }, () -> { closes.incrementAndGet(); throw close; });
            sink.write(0xc3);
            assertSame(write, assertThrows(IOException.class, sink::close));
            assertEquals(List.of(flush, close), List.of(write.getSuppressed()));
            sink.close();
            assertEquals(1, closes.get());
        }
    }

    @Test
    void runtimeFailuresStillFlushAndCleanUp() throws Exception {
        IllegalStateException failure = new IllegalStateException("callback");
        List<String> events = new ArrayList<>();
        OutputStream sink = OutputStreams.lines((line, terminator) -> { throw failure; },
                () -> events.add("flush"), () -> events.add("close"));
        sink.write('x');
        assertSame(failure, assertThrows(IllegalStateException.class, sink::close));
        assertEquals(List.of("flush", "close"), events);
        sink.close();
    }

    @Test
    void callbacksPreserveCheckedErrorsAndUnwrapUncheckedIoErrors() throws Exception {
        IOException failure = new IOException("write");
        for (OutputStream sink : List.of(OutputStreams.text(text -> { throw failure; }),
                OutputStreams.lines((line, terminator) -> { throw new UncheckedIOException(failure); }))) {
            assertSame(failure, assertThrows(IOException.class, () -> sink.write("line\n".getBytes(UTF_8))));
            sink.close();
        }
    }

    @Test
    void byteDelegationPreservesTheOriginalRangeAndLifecycle() throws Exception {
        byte[] source = "bytes".getBytes(UTF_8);
        List<String> events = new ArrayList<>();
        OutputStream sink = OutputStreams.delegate((bytes, offset, length) -> {
            if (length == 3) {
                assertSame(source, bytes);
                assertEquals(1, offset);
            }
            events.add(new String(bytes, offset, length, UTF_8));
        }, () -> events.add("flush"), () -> events.add("close"));
        sink.write(source, 1, 3);
        sink.write('!');
        sink.flush();
        sink.close();
        sink.close();
        assertEquals(List.of("yte", "!", "flush", "close"), events);
        assertThrows(IOException.class, () -> sink.write('x'));
        assertThrows(IndexOutOfBoundsException.class, () -> sink.write(source, -1, 1));
    }

    @Test
    void borrowersSharePendingDataAndCloseIndependentlyWithoutFinalizing() throws Exception {
        List<String> lines = new ArrayList<>();
        AtomicInteger closes = new AtomicInteger();
        OutputStream destination = OutputStreams.lines((line, terminator) -> lines.add(line + terminator),
                () -> { }, closes::incrementAndGet);
        OutputStream first = OutputStreams.borrowed(destination);
        OutputStream second = OutputStreams.borrowed(destination);
        first.write(0xc3);
        first.close();
        assertThrows(IOException.class, () -> first.write('x'));
        second.write(0xa9);
        second.write('\r');
        second.close();
        assertTrue(lines.isEmpty());
        assertEquals(0, closes.get());
        destination.write('\n');
        destination.write('x');
        assertEquals(List.of("é\r\n"), lines);
        destination.close();
        assertEquals(List.of("é\r\n", "x"), lines);
        assertEquals(1, closes.get());
    }

    @Test
    void checkedPrintStreamBridgeDetectsWriteFlushAndCloseErrors() throws Exception {
        for (String operation : List.of("write", "flush", "close")) {
            AtomicInteger closes = new AtomicInteger();
            OutputStream destination = OutputStreams.delegate((bytes, offset, length) -> {
                if (operation.equals("write")) {
                    throw new IOException("write");
                }
            }, () -> {
                if (operation.equals("flush")) {
                    throw new IOException("flush");
                }
            }, () -> {
                closes.incrementAndGet();
                if (operation.equals("close")) {
                    throw new IOException("close");
                }
            });
            OutputStream checked = OutputStreams.checked(new PrintStream(destination, false, UTF_8));
            if (operation.equals("write")) {
                assertThrows(IOException.class, () -> checked.write('x'));
            } else if (operation.equals("flush")) {
                assertThrows(IOException.class, checked::flush);
            }
            assertThrows(IOException.class, checked::close);
            checked.close();
            assertEquals(1, closes.get());
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (OutputStream checked = OutputStreams.checked(new PrintStream(bytes, false, UTF_8))) {
            checked.write("é🙂".getBytes(UTF_8));
        }
        assertEquals("é🙂", bytes.toString(UTF_8));
    }

    @Test
    void uncheckedBridgeCleansUpAfterWriteAndFlushFailure() {
        for (boolean write : new boolean[]{false, true}) {
            IOException primary = new IOException("operation");
            IOException cleanup = new IOException("cleanup");
            AtomicInteger closes = new AtomicInteger();
            OutputStream destination = OutputStreams.delegate((bytes, offset, length) -> {
                if (write) {
                    throw primary;
                }
            }, () -> { throw primary; }, () -> { closes.incrementAndGet(); throw cleanup; });
            OutputStream sink = OutputStreams.unchecked(destination);
            UncheckedIOException failure = assertThrows(UncheckedIOException.class, () -> {
                if (write) {
                    sink.write('x');
                } else {
                    sink.flush();
                }
            });
            assertSame(primary, failure.getCause());
            assertSame(cleanup, failure.getSuppressed()[0].getCause());
            assertEquals(1, closes.get());
        }
    }

    @Test
    void preservesEmptyLinesAndTerminatorsAcrossEveryByteBoundary() throws Exception {
        byte[] bytes = "\né🙂\r\n\rfirst\rsecond\nlast".getBytes(UTF_8);
        List<List<String>> expected = List.of(List.of("", "\n"), List.of("é🙂", "\r\n"), List.of("", "\r"),
                List.of("first", "\r"), List.of("second", "\n"), List.of("last", ""));
        for (int split = 0; split <= bytes.length; split++) {
            List<List<String>> lines = new ArrayList<>();
            OutputStream sink = OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
            try (sink) {
                sink.write(bytes, 0, split);
                sink.flush();
                sink.write(bytes, split, bytes.length - split);
            }
            assertEquals(expected, lines, "split at byte " + split);
        }
    }

    @Test
    void flushRetainsIncompleteUtf8AndPartialLines() throws Exception {
        List<List<String>> lines = new ArrayList<>();
        OutputStream sink = OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
        for (byte value : "é🙂".getBytes(UTF_8)) {
            sink.write(value);
            sink.flush();
            assertTrue(lines.isEmpty());
        }
        sink.write('\r');
        sink.flush();
        assertTrue(lines.isEmpty());
        sink.write('\n');
        assertEquals(List.of(List.of("é🙂", "\r\n")), lines);
        sink.close();
        assertEquals(1, lines.size());
    }

    @Test
    void closeDeliversPendingCrAndFinalUnterminatedText() throws Exception {
        for (String ending : new String[]{"", "\r", "\n", "\r\n"}) {
            List<List<String>> lines = new ArrayList<>();
            OutputStream sink = OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
            sink.write(("text" + ending).getBytes(UTF_8));
            sink.flush();
            sink.close();
            assertEquals(List.of(List.of("text", ending)), lines);
        }
    }

    @Test
    void emptyInputProducesNoLine() throws Exception {
        List<List<String>> lines = new ArrayList<>();
        OutputStream sink = OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
        sink.write(new byte[0]);
        sink.flush();
        sink.close();
        assertTrue(lines.isEmpty());
    }

    @Test
    void consecutiveCrAndLfDeliverEmptyLinesWithoutAddingATrailingLine() throws Exception {
        List<List<String>> lines = new ArrayList<>();
        OutputStream sink = OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
        for (byte value : "\r\r\n\n\r".getBytes(UTF_8)) {
            sink.write(value);
        }
        sink.close();
        assertEquals(List.of(List.of("", "\r"), List.of("", "\r\n"), List.of("", "\n"), List.of("", "\r")),
                lines);
    }

    @Test
    void largeLinesSpanDecoderBuffers() throws Exception {
        String text = "é🙂".repeat(5000);
        List<List<String>> lines = new ArrayList<>();
        OutputStream sink = OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
        sink.write((text + "\r\nlast").getBytes(UTF_8));
        sink.close();
        assertEquals(List.of(List.of(text, "\r\n"), List.of("last", "")), lines);
    }

    @Test
    void closeFinalizesIncompleteUtf8BeforeTheFinalLine() throws Exception {
        List<List<String>> lines = new ArrayList<>();
        OutputStream sink = OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
        sink.write("prefix ".getBytes(UTF_8));
        sink.write(0xc3);
        sink.flush();
        assertTrue(lines.isEmpty());
        sink.close();
        assertEquals(List.of(List.of("prefix �", "")), lines);
    }

    @Test
    void repeatedCloseDoesNotRedeliverTheFinalLine() throws Exception {
        List<List<String>> lines = new ArrayList<>();
        OutputStream sink = OutputStreams.lines((line, terminator) -> lines.add(List.of(line, terminator)));
        sink.write("last".getBytes(UTF_8));
        sink.close();
        sink.close();
        assertEquals(List.of(List.of("last", "")), lines);
        assertThrows(IOException.class, () -> sink.write(new byte[]{1}));
    }

}
