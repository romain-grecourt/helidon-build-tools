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
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import io.helidon.build.common.PrintStreams;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleIoTest {
    @Test
    void lineAdaptersPreserveUnicodeBlankLinesAndEveryTerminatorAcrossByteBoundaries() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Console console = Console.builder().output(bytes).ansi(false).build();
        List<String> lines = new ArrayList<>();
        Console.Output output = console.out().lines(line -> {
            lines.add(line);
            return true;
        }, line -> "[" + line + "]");
        try (OutputStream stream = output.openStream()) {
            for (byte value : "é🙂\r\n\n\rX\rY\nlast".getBytes(UTF_8)) {
                stream.write(value);
                stream.flush();
            }
            assertEquals("[é🙂]\r\n[]\n[]\r[X]\r[Y]\n", bytes.toString(UTF_8));
        }
        assertEquals("[é🙂]\r\n[]\n[]\r[X]\r[Y]\n[last]", bytes.toString(UTF_8));
        assertEquals(List.of("é🙂", "", "", "X", "Y", "last"), lines);
    }

    @Test
    void sessionsFrameIndependentlyAndNeverCloseBorrowedDestinations() throws Exception {
        TrackingDestination destination = new TrackingDestination();
        Console console = Console.builder().output(destination).ansi(false).build();
        Console.Output output = console.out().lines(line -> !line.equals("drop"), line -> "[" + line + "]");
        try (OutputStream first = output.openStream(); OutputStream second = output.openStream()) {
            first.write("first".getBytes(UTF_8));
            second.write("second\r".getBytes(UTF_8));
            second.flush();
            assertEquals("", destination.toString(UTF_8));
            first.write("\n".getBytes(UTF_8));
            second.write("\n".getBytes(UTF_8));
            first.write("drop\nend".getBytes(UTF_8));
        }
        assertEquals("[first]\n[second]\r\n[end]", destination.toString(UTF_8));
        assertFalse(destination.closed);
        console.out().raw().close();
        console.out().print("still open");
        assertTrue(destination.toString(UTF_8).endsWith("still open"));
    }

    @Test
    void loggerAdapterUsesLiteralContentAndOneLoggerTerminator() throws Exception {
        Console recorded = quiet().recording();
        Console.Output output = Console.Output.logging(recorded.logger(), Level.INFO);
        try (OutputStream stream = output.openStream()) {
            stream.write("100% %s é\r".getBytes(UTF_8));
            stream.flush();
            stream.write("\n\nlast".getBytes(UTF_8));
        }
        String eol = System.lineSeparator();
        assertEquals("100% %s é" + eol + eol + "last" + eol, recorded.recorder().output());
    }

    @Test
    void passiveRecordingIsNonDrainingAndIncludesOnlyEmittedLogs() throws Exception {
        Console recorded = quiet().recording();
        assertEquals("", quiet().recorder().output());
        recorded.logger().level(Level.WARN);
        try (Logger.Recorder logs = Logger.recorder(Level.DEBUG).start()) {
            recorded.out().print("$(red output)");
            recorded.err().raw().write("error".getBytes(UTF_8));
            recorded.logger().info("hidden");
            recorded.logger().warn("visible");
            assertEquals(List.of("hidden", "WARNING: visible"), logs.entries());
            assertEquals(List.of(), logs.entries());
        }
        assertEquals("output", recorded.recorder().stdOut());
        assertEquals("errorWARNING: visible" + System.lineSeparator(), recorded.recorder().stdErr());
        String combined = "outputerrorWARNING: visible" + System.lineSeparator();
        assertEquals(combined, recorded.recorder().output());
        assertEquals(combined, recorded.recorder().output());
    }

    @Test
    void recordingCapturesEmittedTransformedLinesAndOmittedLinesStayAbsent() throws Exception {
        Console destination = quiet();
        Console recorded = Console.builder(destination)
                .output(destination.out().lines(line -> !line.equals("drop"), line -> "[" + line + "]"))
                .build().recording();
        try (OutputStream producer = recorded.out().openStream()) {
            producer.write("keep\r\ndrop\nlast".getBytes(UTF_8));
        }
        assertEquals("[keep]\r\n[last]", recorded.recorder().stdOut());
    }

    @Test
    void derivedRecordingCoversReplacementDestinationsWithoutDuplicatingExistingTees() throws Exception {
        Console recorded = quiet().recording();
        ByteArrayOutputStream replacement = new ByteArrayOutputStream();
        Console derived = Console.builder(recorded).output(replacement).build();
        assertSame(recorded.recorder(), derived.recorder());
        derived.logger().info("replaced");
        Console transformed = Console.builder(recorded)
                .error(recorded.err().lines(line -> true, line -> "[" + line + "]")).build();
        try (OutputStream session = transformed.err().openStream()) {
            session.write("error".getBytes(UTF_8));
        }
        assertEquals("replaced" + System.lineSeparator(), replacement.toString(UTF_8));
        assertEquals("replaced" + System.lineSeparator() + "[error]", recorded.recorder().output());
    }

    @Test
    void recordingDecodesSplitUtf8PerProducerBeforeCombiningChannels() throws Exception {
        Console recorded = quiet().recording();
        byte[] emoji = "🙂".getBytes(UTF_8);
        try (OutputStream first = recorded.out().openStream()) {
            first.write(emoji, 0, 2);
            first.flush();
            assertEquals("", recorded.recorder().stdOut());
            recorded.err().print("error");
            first.write(emoji, 2, 2);
        }
        assertEquals("🙂", recorded.recorder().stdOut());
        assertEquals("error🙂", recorded.recorder().output());
    }

    @Test
    void recordingIsThreadSafeAndPreservesObservedChannelOrdering() throws Exception {
        Console recorded = quiet().recording();
        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < 100; i++) {
                recorded.out().raw().print("A");
            }
        });
        CompletableFuture<Void> second = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < 100; i++) {
                recorded.err().raw().print("B");
                recorded.recorder().output();
            }
        });
        CompletableFuture.allOf(first, second).get(5, TimeUnit.SECONDS);
        assertEquals("A".repeat(100), recorded.recorder().stdOut());
        assertEquals("B".repeat(100), recorded.recorder().stdErr());
        assertEquals(200, recorded.recorder().output().length());
    }

    @Test
    void rawAndReadLineShareBufferedInputIncludingCrLfAndUtf8() throws Exception {
        Console console = Console.builder().input(new ByteArrayInputStream("first\r\né🙂\nlast".getBytes(UTF_8))).build();
        assertEquals("first", console.in().readLine());
        assertEquals("é🙂", console.in().readLine());
        assertEquals('l', console.in().raw().read());
        assertEquals("ast", console.in().readLine());
        assertEquals(null, console.in().readLine());
        assertEquals(-1, console.in().raw().read());
    }

    @Test
    void inputHasExclusiveConsumersBoundedReadAheadAndRetainsPendingBytes() throws Exception {
        AtomicInteger read = new AtomicInteger();
        InputStream source = new ByteArrayInputStream(new byte[32_768]) {
            @Override
            public synchronized int read(byte[] bytes, int offset, int length) {
                int count = super.read(bytes, offset, length);
                read.addAndGet(Math.max(0, count));
                return count;
            }

            @Override
            public void close() {
                throw new AssertionError("borrowed input closed");
            }
        };
        Console console = Console.builder().input(source).build();
        InputStream session = console.in().openStream();
        InputStream second = console.in().openStream();
        CompletableFuture<Integer> queued = CompletableFuture.supplyAsync(() -> {
            try {
                return second.read();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        assertThrows(java.util.concurrent.TimeoutException.class, () -> queued.get(20, TimeUnit.MILLISECONDS));
        assertEquals(0, session.read());
        assertTrue(read.get() <= 8192);
        int consumed = read.get();
        session.close();
        assertEquals(0, queued.get(5, TimeUnit.SECONDS));
        second.close();
        assertEquals(0, console.in().raw().read());
        assertEquals(consumed, read.get());
    }

    @Test
    void queuedConsumerStartsDemandAfterAnUnusedOwnerReleasesInput() throws Exception {
        Console console = Console.builder().input(new ByteArrayInputStream(new byte[]{42})).build();
        InputStream first = console.in().openStream();
        InputStream second = console.in().openStream();
        CompletableFuture<Integer> read = CompletableFuture.supplyAsync(() -> {
            try {
                return second.read();
            } catch (IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        });
        assertThrows(java.util.concurrent.TimeoutException.class, () -> read.get(20, TimeUnit.MILLISECONDS));
        first.close();
        assertEquals(42, read.get(5, TimeUnit.SECONDS));
        second.close();
    }

    @Test
    void releasingBlockedConsumerLeavesLateInputForNextConsumer() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        Console console = Console.builder().input(new InputStream() {
            @Override
            public int read() throws IOException {
                entered.countDown();
                try {
                    if (!release.await(5, TimeUnit.SECONDS)) {
                        throw new IOException("test timed out");
                    }
                } catch (InterruptedException e) {
                    throw new IOException(e);
                }
                return 42;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                bytes[offset] = (byte) read();
                return 1;
            }
        }).build();
        InputStream first = console.in().openStream();
        CompletableFuture<Void> waiting = CompletableFuture.runAsync(() -> assertThrows(IOException.class, first::read));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        first.close();
        waiting.get(5, TimeUnit.SECONDS);
        release.countDown();
        assertEquals(42, console.in().raw().read());
    }

    @Test
    void printStreamAdaptersDeliverByteWritesUnicodeAndExactlyOneNewline() throws Exception {
        TrackingDestination bytes = new TrackingDestination();
        PrintStream destination = new PrintStream(bytes, false, UTF_8);
        List<String> observed = new ArrayList<>();
        PrintStream adapter = PrintStreams.accept(destination, observed::add);
        for (byte value : "é🙂".getBytes(UTF_8)) {
            adapter.write(value);
            adapter.flush();
        }
        adapter.println();
        adapter.println("value");
        adapter.close();
        destination.print("tail");
        assertEquals("é🙂" + System.lineSeparator() + "value" + System.lineSeparator() + "tail", bytes.toString(UTF_8));
        assertFalse(bytes.closed);
        assertEquals("é🙂" + System.lineSeparator() + "value" + System.lineSeparator(), String.join("", observed));
    }

    private static Console quiet() {
        return Console.builder().input(InputStream.nullInputStream()).output(OutputStream.nullOutputStream())
                .error(OutputStream.nullOutputStream()).ansi(false).level(Level.INFO).build();
    }

    private static final class TrackingDestination extends ByteArrayOutputStream {
        private boolean closed;

        @Override
        public void close() {
            closed = true;
        }
    }
}
