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
import java.util.concurrent.atomic.AtomicInteger;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.common.console.ConsoleRecorder;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PrintStreamsTest {
    @Test
    void callbackPrintStreamFlushesOnceEvenAfterFinalDecodingFailure() {
        AtomicInteger flushes = new AtomicInteger();
        IllegalStateException failure = new IllegalStateException("print failed");
        PrintStream stream = PrintStreams.delegate(text -> { throw failure; }, flushes::incrementAndGet);
        stream.write(0xc3);
        assertSame(failure, assertThrows(IllegalStateException.class, stream::close));
        stream.close();
        assertEquals(1, flushes.get());
    }

    @Test
    void uncheckedPrintStreamFinalizesItsEncoderAndRetainsSharedPartialLines() throws IOException {
        TrackingDestination destination = new TrackingDestination();
        Console base = Console.builder()
                .output(destination)
                .build();
        OutputStream lines = OutputStreams.lines(base.out().outputStream(), line -> true, line -> "[" + line + "]");
        ConsoleOutput output = ConsoleOutput.create(lines);
        try (PrintStream adapter = output.printStream()) {
            adapter.print("é");
            adapter.print("\uD83D");
            adapter.flush();
            assertEquals("", destination.toString(UTF_8));
            adapter.print("\uDE42");
            adapter.println(" 100% %s");
            adapter.print("tail");
            adapter.flush();
            assertEquals("[é🙂 100% %s]" + System.lineSeparator(), destination.toString(UTF_8));
        }
        assertEquals("[é🙂 100% %s]" + System.lineSeparator(), destination.toString(UTF_8));
        lines.close();
        assertEquals("[é🙂 100% %s]" + System.lineSeparator() + "[tail]",
                destination.toString(UTF_8));
        assertFalse(destination.closed);
        base.out().print("usable");
        assertTrue(destination.toString(UTF_8).endsWith("usable"));
    }

    @Test
    void printStreamClosureRetainsSharedIncompleteUtf8AndFinalizesItsEncoder() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        Console console = Console.builder()
                .output(bytes)
                .recorder(ConsoleRecorder.create())
                .build();
        try (PrintStream adapter = console.out().printStream()) {
            adapter.write(0xf0);
        }
        assertEquals("", console.recorder().output());
        try (PrintStream adapter = console.out().printStream()) {
            adapter.print("\uD83D");
        }
        assertEquals("�?", console.recorder().output());
    }

    @Test
    void writeFailuresAreUncheckedAndCloseTheOwnedProducer() {
        FailingProducer destination = new FailingProducer();
        destination.writeFailure = new IOException("write failed");
        PrintStream adapter = PrintStreams.unchecked(destination);
        assertSame(destination.writeFailure,
                assertThrows(UncheckedIOException.class, () -> adapter.print("fail")).getCause());
        assertEquals(1, destination.closes);
        adapter.close();
        assertEquals(1, destination.closes);
    }

    @Test
    void flushFailuresStillCloseTheOwnedProducer() {
        FailingProducer destination = new FailingProducer();
        destination.flushFailure = new IOException("flush failed");
        PrintStream adapter = PrintStreams.unchecked(destination);
        adapter.print("text");
        assertSame(destination.flushFailure, assertThrows(UncheckedIOException.class, adapter::flush).getCause());
        assertEquals(1, destination.closes);
        adapter.close();
        assertEquals(1, destination.closes);
    }

    @Test
    void closeFailuresAreUncheckedAndCleanupIsAttemptedOnce() {
        FailingProducer destination = new FailingProducer();
        destination.closeFailure = new IOException("close failed");
        PrintStream adapter = PrintStreams.unchecked(destination);
        assertSame(destination.closeFailure, assertThrows(UncheckedIOException.class, adapter::close).getCause());
        assertEquals(1, destination.closes);
        adapter.close();
        assertEquals(1, destination.closes);
    }

    @Test
    void writeFailureRetainsCleanupFailureAsSuppressed() {
        FailingProducer destination = new FailingProducer();
        destination.writeFailure = new IOException("write failed");
        destination.closeFailure = new IOException("close failed");
        PrintStream adapter = PrintStreams.unchecked(destination);
        UncheckedIOException failure = assertThrows(UncheckedIOException.class, () -> adapter.write(42));
        assertSame(destination.writeFailure, failure.getCause());
        assertEquals(1, failure.getSuppressed().length);
        assertSame(destination.closeFailure, failure.getSuppressed()[0].getCause());
        assertEquals(1, destination.closes);
    }

    @Test
    void closeFlushFailureStillAttemptsProducerCleanup() {
        FailingProducer destination = new FailingProducer();
        destination.flushFailure = new IOException("flush failed");
        destination.closeFailure = new IOException("close failed");
        PrintStream adapter = PrintStreams.unchecked(destination);
        UncheckedIOException failure = assertThrows(UncheckedIOException.class, adapter::close);
        assertSame(destination.flushFailure, failure.getCause());
        assertSame(destination.closeFailure, failure.getSuppressed()[0].getCause());
        assertEquals(1, destination.closes);
    }

    @Test
    void borrowedPrintStreamErrorFlagsBecomeUncheckedFailures() {
        FailingProducer destination = new FailingProducer();
        destination.writeFailure = new IOException("write failed");
        PrintStream adapter = PrintStreams.unchecked(new PrintStream(destination, false, UTF_8));
        assertThrows(UncheckedIOException.class, () -> adapter.println("broken"));
        assertEquals(1, destination.closes);
    }

    @Test
    void writeFailureLeavesTheSharedDestinationOpen() throws IOException {
        FailingProducer destination = new FailingProducer();
        destination.writeFailure = new IOException("final write failed");
        ConsoleOutput output = Console.builder().output(destination).build().out();
        OutputStream lines = OutputStreams.lines(output.outputStream(), line -> true, line -> line);
        PrintStream adapter = ConsoleOutput.create(lines).printStream();
        adapter.print("partial");
        assertSame(destination.writeFailure, assertThrows(UncheckedIOException.class, adapter::println).getCause());
        adapter.close();
        lines.close();
        assertEquals(0, destination.closes);
    }

    @Test
    void callbackDelegationKeepsPrintAndFlushIndependent() {
        StringBuilder printed = new StringBuilder();
        AtomicInteger flushes = new AtomicInteger();
        try (PrintStream stream = PrintStreams.delegate(printed::append, flushes::incrementAndGet)) {
            stream.print("literal 100% %s");
            stream.write("é🙂".getBytes(UTF_8), 0, 6);
            assertEquals("literal 100% %sé🙂", printed.toString());
            assertEquals(0, flushes.get());
            stream.flush();
            assertEquals(1, flushes.get());
            stream.write(0xf0);
        }
        assertEquals("literal 100% %sé🙂�", printed.toString());
        assertEquals(2, flushes.get());
    }

    @Test
    void autoFlushPrintsBeforeFlushingAndBorrowsItsDestination() {
        TrackingDestination destination = new TrackingDestination();
        PrintStream borrowed = new PrintStream(destination, false, UTF_8);
        try (PrintStream stream = PrintStreams.autoFlush(borrowed)) {
            stream.print("first");
            assertEquals("first", destination.toString(UTF_8));
            assertTrue(destination.flushes > 0);
            int before = destination.flushes;
            stream.flush();
            assertTrue(destination.flushes > before);
        }
        assertFalse(destination.closed);
        borrowed.print(" usable");
        assertEquals("first usable", destination.toString(UTF_8));
    }

    @Test
    void printStreamsBorrowDestinationsSelectedFromEachBinding() {
        Console first = Console.builder().recorder(ConsoleRecorder.create()).build();
        Console second = Console.builder().recorder(ConsoleRecorder.create()).build();
        PrintStream held;
        try (Console.Binding ignored = Console.bind(first)) {
            held = Console.global().out().printStream();
            held.print("first ");
        }
        try (Console.Binding ignored = Console.bind(second); PrintStream other = Console.global().out().printStream()) {
            held.println("held");
            other.println("second");
        }
        held.close();
        assertEquals("first held" + System.lineSeparator(), first.recorder().output());
        assertEquals("second" + System.lineSeparator(), second.recorder().output());
    }

    private static final class TrackingDestination extends ByteArrayOutputStream {
        private boolean closed;
        private int flushes;

        @Override
        public void flush() {
            flushes++;
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    private static final class FailingProducer extends OutputStream {
        private IOException writeFailure;
        private IOException flushFailure;
        private IOException closeFailure;
        private int closes;

        @Override
        public void write(int value) throws IOException {
            if (writeFailure != null) {
                throw writeFailure;
            }
        }

        @Override
        public void flush() throws IOException {
            if (flushFailure != null) {
                throw flushFailure;
            }
        }

        @Override
        public void close() throws IOException {
            closes++;
            if (closeFailure != null) {
                throw closeFailure;
            }
        }
    }
}
