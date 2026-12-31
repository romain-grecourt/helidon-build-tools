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

import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

import io.helidon.build.common.Unchecked.CheckedBiConsumer;
import io.helidon.build.common.Unchecked.CheckedConsumer;
import io.helidon.build.common.Unchecked.CheckedRunnable;

/**
 * Output stream adapters with explicit destination ownership.
 */
public final class OutputStreams {
    private OutputStreams() {
    }

    /**
     * Incrementally decode UTF-8 text and append it to each supplied builder.
     * The caller coordinates access to builders shared with other streams or threads.
     *
     * @param destinations builders to append to
     * @return text adapter
     */
    public static OutputStream text(StringBuilder... destinations) {
        return new TextCapture(List.of(destinations));
    }

    /**
     * Decode UTF-8 text and print it using the borrowed destination's encoding.
     * Closing finishes the decoder and flushes the destination.
     *
     * @param destination borrowed print stream
     * @return owned text adapter
     */
    public static OutputStream text(PrintStream destination) {
        return new NativeTextOutput(Objects.requireNonNull(destination));
    }

    static OutputStream text(CheckedConsumer<String, IOException> write, CheckedRunnable<IOException> flush) {
        return new CallbackText(write, flush);
    }

    /**
     * Incrementally decode UTF-8 lines and deliver their text without terminators.
     * Closing the stream delivers any unfinished line.
     *
     * @param writeLine line text callback
     * @return line adapter
     */
    public static OutputStream lines(CheckedConsumer<String, IOException> writeLine) {
        Objects.requireNonNull(writeLine);
        return lines(StandardCharsets.UTF_8, (line, terminator) -> writeLine.accept(line));
    }

    static OutputStream lines(Charset charset, CheckedBiConsumer<String, String, IOException> writeLine) {
        return new CallbackLines(charset, Objects.requireNonNull(writeLine));
    }

    /**
     * Print the accepted lines from a UTF-8 byte stream with their original terminators.
     * Closing prints any final partial line and closes the text destination.
     *
     * @param destination owned text destination
     * @param filter line filter
     * @param transform line transformation
     * @return owned line adapter
     */
    public static OutputStream filterLines(PrintStream destination,
                                           Predicate<String> filter,
                                           Function<String, String> transform) {
        return new FilteredLines(destination, filter, transform);
    }

    /**
     * Resolve a borrowed destination for each write or flush.
     * Closing the adapter flushes the selected destination and leaves it open.
     *
     * @param destination supplier of an already-open destination
     * @return forwarding adapter
     */
    public static OutputStream forwarding(Supplier<? extends OutputStream> destination) {
        return new ForwardingOutput(Objects.requireNonNull(destination));
    }

    /**
     * Borrow a destination. Closing the wrapper flushes without closing or finalizing the destination.
     * Writes after wrapper closure fail. Print stream error flags and unchecked I/O failures become checked failures.
     *
     * @param destination borrowed destination
     * @return independently closeable wrapper
     */
    public static OutputStream borrowed(OutputStream destination) {
        Objects.requireNonNull(destination);
        if (destination instanceof PrintStream) {
            return new CheckedPrintOutput((PrintStream) destination, false);
        }
        return new BorrowedOutput(destination);
    }

    /**
     * Propagate I/O failures as {@link UncheckedIOException}, closing the owned destination after write or flush failure.
     * Closing propagates to the destination once. Cleanup failures are suppressed on the original failure.
     *
     * @param destination owned destination
     * @return unchecked adapter
     */
    static OutputStream unchecked(OutputStream destination) {
        Objects.requireNonNull(destination);
        if (destination instanceof PrintStream) {
            return new UncheckedOutputStream(new CheckedPrintOutput((PrintStream) destination, true));
        }
        return new UncheckedOutputStream(destination);
    }

    private abstract static class OutputStreamAdapter extends OutputStream {
        private final ReentrantLock lock = new ReentrantLock();
        private boolean closed;

        @Override
        public final void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public final void write(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            lock.lock();
            try {
                if (closed) {
                    throw new IOException("Stream is closed");
                }
                writeBytes(bytes, offset, length);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            } finally {
                lock.unlock();
            }
        }

        @Override
        public final void flush() throws IOException {
            lock.lock();
            try {
                if (!closed) {
                    doFlush();
                }
            } catch (UncheckedIOException e) {
                throw e.getCause();
            } finally {
                lock.unlock();
            }
        }

        @Override
        public final void close() throws IOException {
            lock.lock();
            try {
                if (!closed) {
                    closed = true;
                    doClose();
                }
            } catch (UncheckedIOException e) {
                throw e.getCause();
            } finally {
                lock.unlock();
            }
        }

        abstract void writeBytes(byte[] bytes, int offset, int length) throws IOException;

        abstract void doFlush() throws IOException;

        void doClose() throws IOException {
            doFlush();
        }
    }

    private static final class ForwardingOutput extends OutputStreamAdapter {
        private final Supplier<? extends OutputStream> destination;

        ForwardingOutput(Supplier<? extends OutputStream> destination) {
            this.destination = destination;
        }

        @Override
        void writeBytes(byte[] bytes, int offset, int length) throws IOException {
            destination.get().write(bytes, offset, length);
        }

        @Override
        void doFlush() throws IOException {
            destination.get().flush();
        }
    }

    private static final class BorrowedOutput extends OutputStreamAdapter {
        private final OutputStream destination;

        BorrowedOutput(OutputStream destination) {
            this.destination = destination;
        }

        @Override
        void writeBytes(byte[] bytes, int offset, int length) throws IOException {
            destination.write(bytes, offset, length);
        }

        @Override
        void doFlush() throws IOException {
            destination.flush();
        }
    }

    private static final class CheckedPrintOutput extends OutputStreamAdapter {
        private final PrintStream destination;
        private final boolean owned;

        CheckedPrintOutput(PrintStream destination, boolean owned) {
            this.destination = destination;
            this.owned = owned;
        }

        @Override
        void writeBytes(byte[] bytes, int offset, int length) throws IOException {
            destination.write(bytes, offset, length);
            checkError();
        }

        void print(String text) throws IOException {
            destination.print(text);
            checkError();
        }

        @Override
        void doFlush() throws IOException {
            checkError();
        }

        @Override
        void doClose() throws IOException {
            if (owned) {
                destination.close();
            }
            checkError();
        }

        void checkError() throws IOException {
            if (destination.checkError()) {
                throw new IOException("Print stream destination failed");
            }
        }
    }

    private abstract static class DecodingOutput extends OutputStreamAdapter {
        private final Charset charset;
        private CharsetDecoder decoder;
        private ByteBuffer bytes;
        private CharBuffer chars;

        DecodingOutput(Charset charset) {
            this.charset = Objects.requireNonNull(charset);
        }

        @Override
        final void writeBytes(byte[] source, int offset, int length) throws IOException {
            while (length > 0) {
                initialize();
                int count = Math.min(length, bytes.remaining());
                bytes.put(source, offset, count);
                offset += count;
                length -= count;
                decode(false);
            }
        }

        @Override
        void doFlush() throws IOException {
        }

        @Override
        final void doClose() throws IOException {
            CloseFailures failures = new CloseFailures();
            try {
                finishDecoding();
            } catch (IOException | RuntimeException | Error e) {
                failures.add(e);
            }
            try {
                finishText();
            } catch (IOException | RuntimeException | Error e) {
                failures.add(e);
            }
            try {
                doFlush();
            } catch (IOException | RuntimeException | Error e) {
                failures.add(e);
            }
            try {
                closeDestination();
            } catch (RuntimeException | Error e) {
                failures.add(e);
            }
            failures.throwIfAny();
        }

        abstract void writeText(String text) throws IOException;

        void finishText() throws IOException {
        }

        void closeDestination() {
        }

        void finishDecoding() throws IOException {
            if (decoder != null) {
                decode(true);
            }
        }

        void initialize() {
            if (decoder == null) {
                decoder = charset.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPLACE)
                        .onUnmappableCharacter(CodingErrorAction.REPLACE);
                bytes = ByteBuffer.allocate(8192);
                chars = CharBuffer.allocate(8192);
            }
        }

        void decode(boolean end) throws IOException {
            while (true) {
                bytes.flip();
                CoderResult result;
                try {
                    result = decoder.decode(bytes, chars, end);
                } finally {
                    bytes.compact();
                }
                emit();
                if (!result.isOverflow()) {
                    break;
                }
            }
            if (end) {
                while (decoder.flush(chars).isOverflow()) {
                    emit();
                }
                emit();
            }
        }

        void emit() throws IOException {
            chars.flip();
            String text = chars.toString();
            chars.clear();
            if (!text.isEmpty()) {
                writeText(text);
            }
        }
    }

    private static final class CallbackText extends DecodingOutput {
        private final CheckedConsumer<String, IOException> write;
        private final CheckedRunnable<IOException> flush;

        CallbackText(CheckedConsumer<String, IOException> write, CheckedRunnable<IOException> flush) {
            super(StandardCharsets.UTF_8);
            this.write = Objects.requireNonNull(write);
            this.flush = Objects.requireNonNull(flush);
        }

        @Override
        void writeText(String text) throws IOException {
            write.accept(text);
        }

        @Override
        void doFlush() throws IOException {
            flush.run();
        }
    }

    private static final class TextCapture extends DecodingOutput {
        private final List<StringBuilder> destinations;

        TextCapture(List<StringBuilder> destinations) {
            super(StandardCharsets.UTF_8);
            this.destinations = destinations;
        }

        @Override
        void writeText(String text) {
            for (StringBuilder destination : destinations) {
                destination.append(text);
            }
        }
    }

    private static final class NativeTextOutput extends DecodingOutput {
        private final CheckedPrintOutput destination;

        NativeTextOutput(PrintStream destination) {
            super(StandardCharsets.UTF_8);
            this.destination = new CheckedPrintOutput(destination, false);
        }

        @Override
        void writeText(String text) throws IOException {
            destination.print(text);
        }

        @Override
        void doFlush() throws IOException {
            destination.flush();
        }
    }

    private abstract static class LineOutput extends DecodingOutput {
        private StringBuilder line;
        private boolean cr;

        LineOutput(Charset charset) {
            super(charset);
        }

        @Override
        final void writeText(String text) throws IOException {
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                if (cr) {
                    cr = false;
                    emit(ch == '\n' ? "\r\n" : "\r");
                    if (ch == '\n') {
                        continue;
                    }
                }
                if (ch == '\r') {
                    cr = true;
                } else if (ch == '\n') {
                    emit("\n");
                } else {
                    if (line == null) {
                        line = new StringBuilder();
                    }
                    line.append(ch);
                }
            }
        }

        @Override
        final void finishText() throws IOException {
            if (cr) {
                cr = false;
                emit("\r");
            } else if (line != null && line.length() > 0) {
                emit("");
            }
        }

        abstract void writeLine(String text, String terminator) throws IOException;

        void emit(String terminator) throws IOException {
            String text = line == null ? "" : line.toString();
            if (line != null) {
                line.setLength(0);
            }
            writeLine(text, terminator);
        }
    }

    private static final class CallbackLines extends LineOutput {
        private final CheckedBiConsumer<String, String, IOException> write;

        CallbackLines(Charset charset, CheckedBiConsumer<String, String, IOException> write) {
            super(charset);
            this.write = write;
        }

        @Override
        void writeLine(String text, String terminator) throws IOException {
            write.accept(text, terminator);
        }
    }

    private static final class FilteredLines extends LineOutput {
        private final PrintStream destination;
        private final Predicate<String> filter;
        private final Function<String, String> transform;

        FilteredLines(PrintStream destination, Predicate<String> filter, Function<String, String> transform) {
            super(StandardCharsets.UTF_8);
            this.destination = Objects.requireNonNull(destination);
            this.filter = Objects.requireNonNull(filter);
            this.transform = Objects.requireNonNull(transform);
        }

        @Override
        void writeLine(String text, String terminator) {
            if (filter.test(text)) {
                destination.print(transform.apply(text) + terminator);
            }
        }

        @Override
        void doFlush() {
            destination.flush();
        }

        @Override
        void closeDestination() {
            destination.close();
        }
    }

    private static final class UncheckedOutputStream extends OutputStream {
        private final OutputStream destination;
        private boolean closed;

        UncheckedOutputStream(OutputStream destination) {
            this.destination = destination;
        }

        @Override
        public void write(int value) {
            try {
                ensureOpen();
                destination.write(value);
            } catch (IOException e) {
                throw failed(e);
            } catch (RuntimeException | Error e) {
                cleanup(e);
                throw e;
            }
        }

        @Override
        public void write(byte[] bytes, int offset, int length) {
            try {
                ensureOpen();
                destination.write(bytes, offset, length);
            } catch (IOException e) {
                throw failed(e);
            } catch (RuntimeException | Error e) {
                cleanup(e);
                throw e;
            }
        }

        @Override
        public void flush() {
            if (!closed) {
                try {
                    destination.flush();
                } catch (IOException e) {
                    throw failed(e);
                } catch (RuntimeException | Error e) {
                    cleanup(e);
                    throw e;
                }
            }
        }

        @Override
        public void close() {
            if (!closed) {
                closed = true;
                try {
                    destination.close();
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            }
        }

        void ensureOpen() throws IOException {
            if (closed) {
                throw new IOException("Producer is closed");
            }
        }

        UncheckedIOException failed(IOException cause) {
            UncheckedIOException failure = new UncheckedIOException(cause);
            cleanup(failure);
            return failure;
        }

        void cleanup(Throwable failure) {
            try {
                close();
            } catch (RuntimeException | Error e) {
                if (failure != e) {
                    failure.addSuppressed(e);
                }
            }
        }
    }
}
