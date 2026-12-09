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
import static java.util.stream.Collectors.toList;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConsoleIoTest {
    @Test
    void lineAdaptersPreserveUnicodeBlankLinesAndEveryTerminatorAcrossByteBoundaries() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Console console = Console.builder()
                .output(bytes)
                .ansi(false)
                .build();
        List<String> lines = new ArrayList<>();
        ConsoleOutput output = console.out().lines(line -> {
            lines.add(line);
            return true;
        }, line -> "[" + line + "]");
        Console adapted = Console.builder()
                .from(console)
                .output(output)
                .build();
        try (OutputStream stream = adapted.out().outputStream()) {
            for (byte value : "é🙂\r\n\n\rX\rY\nlast".getBytes(UTF_8)) {
                stream.write(value);
                stream.flush();
            }
            assertEquals("[é🙂]\r\n[]\n[]\r[X]\r[Y]\n", bytes.toString(UTF_8));
        }
        assertEquals("[é🙂]\r\n[]\n[]\r[X]\r[Y]\n", bytes.toString(UTF_8));
        adapted.out().println();
        assertEquals("[é🙂]\r\n[]\n[]\r[X]\r[Y]\n[last]" + System.lineSeparator(), bytes.toString(UTF_8));
        assertEquals(List.of("é🙂", "", "", "X", "Y", "last"), lines);
    }

    @Test
    void borrowersShareFramingAndNeverCloseBorrowedDestinations() throws Exception {
        TrackingDestination destination = new TrackingDestination();
        Console console = Console.builder()
                .output(destination)
                .ansi(false)
                .build();
        ConsoleOutput output = console.out().lines(line -> !line.equals("drop"), line -> "[" + line + "]");
        Console adapted = Console.builder()
                .from(console)
                .output(output)
                .build();
        try (OutputStream first = adapted.out().outputStream(); OutputStream second = adapted.out().outputStream()) {
            first.write("first".getBytes(UTF_8));
            second.write("second\r".getBytes(UTF_8));
            second.flush();
            assertEquals("", destination.toString(UTF_8));
            first.write("\n".getBytes(UTF_8));
            second.write("\n".getBytes(UTF_8));
            first.write("drop\nend".getBytes(UTF_8));
        }
        assertEquals("[firstsecond]\r\n[]\n", destination.toString(UTF_8));
        adapted.out().println();
        assertEquals("[firstsecond]\r\n[]\n[end]" + System.lineSeparator(), destination.toString(UTF_8));
        assertFalse(destination.closed);
        console.out().flush();
        console.out().render("still open");
        assertTrue(destination.toString(UTF_8).endsWith("still open"));
    }

    @Test
    void loggerAdapterUsesLiteralContentAndOneLoggerTerminator() throws Exception {
        Console recorded = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        Console console = quiet();
        ConsoleOutput output = ConsoleOutput.logging(Logger.create(recorded, Level.INFO), Level.INFO);
        Console adapted = Console.builder()
                .from(console)
                .output(output)
                .build();
        try (OutputStream stream = adapted.out().outputStream()) {
            stream.write("100% %s é\r".getBytes(UTF_8));
            stream.flush();
            stream.write("\n\nlast".getBytes(UTF_8));
        }
        String eol = System.lineSeparator();
        assertEquals("100% %s é" + eol + eol, recorded.recorder().output());
        adapted.out().println();
        assertEquals("100% %s é" + eol + eol + "last" + eol, recorded.recorder().output());
    }

    @Test
    void passiveRecordingIsNonDrainingAndIncludesOnlyEmittedLogs() throws Exception {
        Console recorded = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        assertEquals("", quiet().recorder().output());
        try (Logger.Recorder logs = Logger.recorder(Level.DEBUG).start()) {
            recorded.out().render("$(red output)");
            recorded.err().print("error");
            Logger.create(recorded, Level.WARN).info("hidden");
            Logger.create(recorded, Level.INFO).warn("visible");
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
        Console recorded = Console.builder()
                .from(destination)
                .output(destination.out().lines(line -> !line.equals("drop"), line -> "[" + line + "]"))
                .recorder(ConsoleRecorder.create())
                .build();
        try (OutputStream producer = recorded.out().outputStream()) {
            producer.write("keep\r\ndrop\nlast".getBytes(UTF_8));
        }
        assertEquals("[keep]\r\n", recorded.recorder().stdOut());
        recorded.out().println();
        assertEquals("[keep]\r\n[last]" + System.lineSeparator(), recorded.recorder().stdOut());
    }

    @Test
    void derivedRecordingCoversReplacementDestinationsWithoutDuplicatingExistingTees() throws Exception {
        Console recorded = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        ByteArrayOutputStream replacement = new ByteArrayOutputStream();
        Console derived = Console.builder()
                .from(recorded)
                .output(replacement)
                .build();
        assertSame(recorded.recorder(), derived.recorder());
        Logger.create(derived, Level.INFO).info("replaced");
        Console transformed = Console.builder()
                .from(recorded)
                .error(recorded.err().lines(line -> true, line -> "[" + line + "]"))
                .build();
        try (OutputStream session = transformed.err().outputStream()) {
            session.write("error".getBytes(UTF_8));
        }
        assertEquals("replaced" + System.lineSeparator(), replacement.toString(UTF_8));
        assertEquals("replaced" + System.lineSeparator(), recorded.recorder().output());
        transformed.err().println();
        assertEquals("replaced" + System.lineSeparator() + "[error]" + System.lineSeparator(), recorded.recorder().output());
    }

    @Test
    void recordingDecodesSplitUtf8PerProducerBeforeCombiningChannels() throws Exception {
        Console recorded = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        byte[] emoji = "🙂".getBytes(UTF_8);
        try (OutputStream first = recorded.out().outputStream()) {
            first.write(emoji, 0, 2);
            first.flush();
            assertEquals("", recorded.recorder().stdOut());
            recorded.err().render("error");
            first.write(emoji, 2, 2);
        }
        assertEquals("🙂", recorded.recorder().stdOut());
        assertEquals("error🙂", recorded.recorder().output());
    }

    @Test
    void recordingIsThreadSafeAndPreservesObservedChannelOrdering() throws Exception {
        Console recorded = Console.builder()
                .from(quiet())
                .recorder(ConsoleRecorder.create())
                .build();
        CompletableFuture<Void> first = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < 100; i++) {
                recorded.out().print("A");
            }
        });
        CompletableFuture<Void> second = CompletableFuture.runAsync(() -> {
            for (int i = 0; i < 100; i++) {
                recorded.err().print("B");
                recorded.recorder().output();
            }
        });
        CompletableFuture.allOf(first, second).get(5, TimeUnit.SECONDS);
        assertEquals("A".repeat(100), recorded.recorder().stdOut());
        assertEquals("B".repeat(100), recorded.recorder().stdErr());
        assertEquals(200, recorded.recorder().output().length());
    }

    @Test
    void directReadsAndReadLineShareBufferedInputIncludingCrLfAndUtf8() throws Exception {
        Console console = Console.builder()
                .input(new ByteArrayInputStream("first\r\né🙂\nlast".getBytes(UTF_8)))
                .build();
        assertEquals("first", console.in().readLine());
        assertEquals("é🙂", console.in().readLine());
        assertEquals('l', console.in().read());
        assertEquals("ast", console.in().readLine());
        assertEquals(null, console.in().readLine());
        assertEquals(-1, console.in().read());
    }

    @Test
    void directBulkReadsUsePendingBytesAndReleaseOwnershipWithoutClosingSource() throws Exception {
        ConsoleInput input = Console.builder()
                .input(new ByteArrayInputStream("line\r\né🙂tail".getBytes(UTF_8)) {
                    @Override
                    public void close() {
                        throw new AssertionError("borrowed input closed");
                    }
                })
                .build().in();
        assertEquals("line", input.readLine());
        byte[] bytes = new byte[16];
        assertEquals(10, input.read(bytes, 2, 12));
        assertEquals("é🙂tail", new String(bytes, 2, 10, UTF_8));
        assertEquals(0, input.read(bytes, 1, 0));
        assertThrows(IndexOutOfBoundsException.class, () -> input.read(bytes, -1, 1));
        try (InputStream consumer = input.stream()) {
            assertEquals(-1, consumer.read());
        }
        assertEquals(-1, input.read());
    }

    @Test
    void cachedGlobalInputFollowsBindingsAndOwnedConsumersCaptureTheirSource() throws Exception {
        Console first = Console.builder()
                .input(new ByteArrayInputStream("ab".getBytes(UTF_8)))
                .build();
        Console second = Console.builder()
                .input(new ByteArrayInputStream("xy".getBytes(UTF_8)))
                .build();
        ConsoleInput cached = Console.global().in();
        InputStream selected;
        try (Console.Binding ignored = Console.bind(first)) {
            selected = cached.stream();
        }
        try (Console.Binding ignored = Console.bind(second); InputStream consumer = selected) {
            assertEquals('x', cached.read());
            assertEquals('a', consumer.read());
        }
        assertEquals('b', first.in().read());
        assertEquals('y', second.in().read());
    }

    @Test
    void inputCapabilitiesFollowBindingsDetachmentAndPriorConsumption() throws Exception {
        ConsoleInput input = ConsoleInput.create(new ByteArrayInputStream("line\r\npending".getBytes(UTF_8)), true);
        Console source = Console.builder()
                .input(input)
                .build();
        ConsoleInput forwarding = Console.global().in();
        Console detached;
        try (Console.Binding ignored = Console.bind(source)) {
            assertTrue(forwarding.inheritable());
            assertFalse(forwarding.exhausted());
            detached = Console.global().detach();
        }
        Console empty = Console.builder()
                .input(ConsoleInput.empty())
                .build();
        try (Console.Binding ignored = Console.bind(empty)) {
            assertFalse(forwarding.inheritable());
            assertTrue(forwarding.exhausted());
            assertTrue(detached.in().inheritable());
            assertFalse(detached.in().exhausted());
        }
        assertEquals("line", source.in().readLine());
        assertFalse(detached.in().inheritable());
        assertFalse(detached.in().exhausted());
        assertEquals("pending", detached.in().readLine());
        assertFalse(source.in().inheritable());
        assertTrue(source.in().exhausted());
        try (Console.Binding ignored = Console.bind(source)) {
            assertFalse(forwarding.inheritable());
            assertTrue(forwarding.exhausted());
        }
    }

    @Test
    void acquiringAnyConsumerPermanentlyDisablesInheritanceWithoutReading() throws Exception {
        ConsoleInput input = ConsoleInput.create(new InputStream() {
            @Override
            public int read() {
                throw new AssertionError("consumer acquisition must not read input");
            }
        }, true);
        assertTrue(input.inheritable());
        assertFalse(input.exhausted());
        try (InputStream consumer = input.stream(); InputStream queued = input.stream()) {
            assertFalse(input.inheritable());
            assertFalse(input.exhausted());
        }
        assertFalse(input.inheritable());
        assertFalse(input.exhausted());
        Console explicit = Console.builder()
                .input(System.in)
                .build();
        assertFalse(explicit.in().inheritable());
        assertFalse(explicit.in().exhausted());
    }

    @Test
    void emptyInputRemainsExhaustedAfterConsumerAcquisitionAndReads() throws Exception {
        List<Thread> helpers = Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals("console-input")).collect(toList());
        ConsoleInput empty = ConsoleInput.empty();
        assertFalse(empty.inheritable());
        assertTrue(empty.exhausted());
        try (InputStream consumer = empty.stream()) {
            assertTrue(empty.exhausted());
            assertEquals(-1, consumer.read());
            assertTrue(empty.exhausted());
        }
        assertFalse(empty.inheritable());
        assertTrue(empty.exhausted());
        assertEquals(-1, empty.read());
        assertEquals(null, empty.readLine());
        assertTrue(empty.exhausted());
        assertTrue(helpers.containsAll(Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals("console-input")).collect(toList())));
    }

    @Test
    void capabilityQueriesDoNotReadOrStartHelpersAndRequireObservedEof() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        ConsoleInput input = Console.builder()
                .input(new ByteArrayInputStream(new byte[]{42, 43}) {
                    @Override
                    public synchronized int read(byte[] bytes, int offset, int length) {
                        reads.incrementAndGet();
                        return super.read(bytes, offset, length);
                    }
                })
                .build().in();
        List<Thread> helpers = Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals("console-input")).collect(toList());
        for (int i = 0; i < 100; i++) {
            assertFalse(input.inheritable());
            assertFalse(input.exhausted());
        }
        assertEquals(0, reads.get());
        assertTrue(helpers.containsAll(Thread.getAllStackTraces().keySet().stream()
                .filter(thread -> thread.getName().equals("console-input")).collect(toList())));
        assertEquals(42, input.read());
        assertFalse(input.exhausted());
        assertEquals(43, input.read());
        assertEquals(1, reads.get());
        assertFalse(input.exhausted());
        assertEquals(1, reads.get());
        assertEquals(-1, input.read());
        assertEquals(2, reads.get());
        assertTrue(input.exhausted());
    }

    @Test
    void unknownEofAndInputFailuresDoNotCountAsExhaustion() {
        for (boolean unchecked : new boolean[]{false, true}) {
            ConsoleInput input = Console.builder()
                    .input(new InputStream() {
                        @Override
                        public int read() throws IOException {
                            if (unchecked) {
                                throw new IllegalStateException("failed input");
                            }
                            throw new IOException("failed input");
                        }
                    })
                    .build().in();
            assertFalse(input.exhausted());
            assertThrows(IOException.class, input::read);
            assertFalse(input.exhausted());
            assertFalse(input.inheritable());
            assertThrows(IOException.class, input::read);
            assertFalse(input.exhausted());
        }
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
        Console console = Console.builder()
                .input(source)
                .build();
        InputStream session = console.in().stream();
        InputStream second = console.in().stream();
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
        assertEquals(0, console.in().read());
        assertEquals(consumed, read.get());
    }

    @Test
    void queuedConsumerStartsDemandAfterAnUnusedOwnerReleasesInput() throws Exception {
        Console console = Console.builder()
                .input(new ByteArrayInputStream(new byte[]{42}))
                .build();
        InputStream first = console.in().stream();
        InputStream second = console.in().stream();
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
        Console console = Console.builder()
                .input(new InputStream() {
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
                })
                .build();
        InputStream first = console.in().stream();
        CompletableFuture<Void> waiting = CompletableFuture.runAsync(() -> assertThrows(IOException.class, first::read));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        first.close();
        waiting.get(5, TimeUnit.SECONDS);
        release.countDown();
        assertEquals(42, console.in().read());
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
        return Console.builder()
                .input(InputStream.nullInputStream())
                .output(OutputStream.nullOutputStream())
                .error(OutputStream.nullOutputStream())
                .ansi(false)
                .build();
    }

    private static final class TrackingDestination extends ByteArrayOutputStream {
        private boolean closed;

        @Override
        public void close() {
            closed = true;
        }
    }
}
