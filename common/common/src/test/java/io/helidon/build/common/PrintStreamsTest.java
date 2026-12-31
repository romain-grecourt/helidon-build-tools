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

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.sameInstance;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PrintStreamsTest {
    @Test
    void testFlushesAfterDecodeFailure() {
        var flushes = new AtomicInteger();
        var failure = new IllegalStateException("print failed");
        var stream = PrintStreams.delegate(text -> { throw failure; }, flushes::incrementAndGet);
        stream.write(0xc3);
        assertThat(assertThrows(IllegalStateException.class, stream::close), sameInstance(failure));
        stream.close();
        assertThat(flushes.get(), is(1));
    }

    @Test
    void testCloseLeavesPartialLinesPending() throws IOException {
        var destination = new TrackingDestination();
        try (var lines = Console.Output.create(destination).transformLines(line -> "[" + line + "]").outputStream()) {
            try (var stream = PrintStreams.unchecked(OutputStreams.borrowed(lines))) {
                stream.print("é🙂");
            }
            assertThat(destination.toString(UTF_8), is(""));
            lines.write('\n');
        }
        assertThat(destination.toString(UTF_8), is("[é🙂]\n"));
        assertThat(destination.closed, is(false));
    }

    @Test
    void testCloseFinishesTheUtf16Encoder() throws IOException {
        var text = new StringBuilder();
        try (var destination = OutputStreams.text(text);
             var stream = PrintStreams.unchecked(OutputStreams.borrowed(destination))) {
            stream.print("\uD83D");
            stream.close();
            assertThat(text.toString(), is("?"));
        }
    }

    @Test
    void testClosesOnWriteFailure() {
        var destination = new FailingProducer();
        destination.writeFailure = new IOException("write failed");
        var adapter = PrintStreams.unchecked(destination);
        assertThat(assertThrows(UncheckedIOException.class, () -> adapter.print("fail")).getCause(),
                sameInstance(destination.writeFailure));
        assertThat(destination.closes, is(1));
        adapter.close();
        assertThat(destination.closes, is(1));
    }

    @Test
    void testClosesOnFlushFailure() {
        var destination = new FailingProducer();
        destination.flushFailure = new IOException("flush failed");
        var adapter = PrintStreams.unchecked(destination);
        adapter.print("text");
        assertThat(assertThrows(UncheckedIOException.class, adapter::flush).getCause(), sameInstance(destination.flushFailure));
        assertThat(destination.closes, is(1));
        adapter.close();
        assertThat(destination.closes, is(1));
    }

    @Test
    void testReportsCloseFailureOnce() {
        var destination = new FailingProducer();
        destination.closeFailure = new IOException("close failed");
        var adapter = PrintStreams.unchecked(destination);
        assertThat(assertThrows(UncheckedIOException.class, adapter::close).getCause(), sameInstance(destination.closeFailure));
        assertThat(destination.closes, is(1));
        adapter.close();
        assertThat(destination.closes, is(1));
    }

    @Test
    void testSuppressesCleanupFailure() {
        var destination = new FailingProducer();
        destination.writeFailure = new IOException("write failed");
        destination.closeFailure = new IOException("close failed");
        var adapter = PrintStreams.unchecked(destination);
        var failure = assertThrows(UncheckedIOException.class, () -> adapter.write(42));
        assertThat(failure.getCause(), sameInstance(destination.writeFailure));
        assertThat(failure.getSuppressed().length, is(1));
        assertThat(failure.getSuppressed()[0].getCause(), sameInstance(destination.closeFailure));
        assertThat(destination.closes, is(1));
    }

    @Test
    void testCloseAttemptsCleanup() {
        var destination = new FailingProducer();
        destination.flushFailure = new IOException("flush failed");
        destination.closeFailure = new IOException("close failed");
        var adapter = PrintStreams.unchecked(destination);
        var failure = assertThrows(UncheckedIOException.class, adapter::close);
        assertThat(failure.getCause(), sameInstance(destination.flushFailure));
        assertThat(failure.getSuppressed()[0].getCause(), sameInstance(destination.closeFailure));
        assertThat(destination.closes, is(1));
    }

    @Test
    void testReportsBorrowedStreamError() {
        var destination = new FailingProducer();
        destination.writeFailure = new IOException("write failed");
        var adapter = PrintStreams.unchecked(new PrintStream(destination, false, UTF_8));
        assertThrows(UncheckedIOException.class, () -> adapter.println("broken"));
        assertThat(destination.closes, is(1));
    }

    @Test
    void testFailureKeepsDestinationOpen() throws IOException {
        var destination = new FailingProducer();
        destination.writeFailure = new IOException("final write failed");
        var lines = Console.Output.create(destination).filterLines(line -> true).outputStream();
        var adapter = PrintStreams.unchecked(OutputStreams.borrowed(lines));
        adapter.print("partial");
        assertThat(assertThrows(UncheckedIOException.class, adapter::println).getCause(), sameInstance(destination.writeFailure));
        adapter.close();
        lines.close();
        assertThat(destination.closes, is(0));
    }

    @Test
    void testDelegatesPrintAndFlush() {
        var printed = new StringBuilder();
        var flushes = new AtomicInteger();
        try (var stream = PrintStreams.delegate(printed::append, flushes::incrementAndGet)) {
            stream.print("literal 100% %s");
            stream.write("é🙂".getBytes(UTF_8), 0, 6);
            assertThat(printed.toString(), is("literal 100% %sé🙂"));
            assertThat(flushes.get(), is(0));
            stream.flush();
            assertThat(flushes.get(), is(1));
            stream.write(0xf0);
        }
        assertThat(printed.toString(), is("literal 100% %sé🙂�"));
        assertThat(flushes.get(), is(2));
    }

    @Test
    void testAutoFlushBorrowsDestination() {
        var destination = new TrackingDestination();
        var borrowed = new PrintStream(destination, false, UTF_8);
        try (var stream = PrintStreams.autoFlush(borrowed)) {
            stream.print("first");
            assertThat(destination.toString(UTF_8), is("first"));
            assertThat(destination.flushes > 0, is(true));
            var before = destination.flushes;
            stream.flush();
            assertThat(destination.flushes > before, is(true));
        }
        assertThat(destination.closed, is(false));
        borrowed.print(" usable");
        assertThat(destination.toString(UTF_8), is("first usable"));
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
