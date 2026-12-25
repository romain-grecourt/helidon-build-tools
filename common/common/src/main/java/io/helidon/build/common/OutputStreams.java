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
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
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
    private static final CheckedRunnable<IOException> NOOP = () -> { };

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
        List<StringBuilder> builders = List.of(destinations);
        return text(value -> {
            for (StringBuilder builder : builders) {
                builder.append(value);
            }
        });
    }

    /**
     * Incrementally decode UTF-8 text, replacing malformed input.
     *
     * @param write decoded text callback
     * @return text adapter
     */
    public static OutputStream text(CheckedConsumer<String, IOException> write) {
        return text(write, NOOP, NOOP);
    }

    /**
     * Incrementally decode UTF-8 text with lifecycle callbacks.
     * Flushing retains incomplete characters. Closing finalizes text, flushes, and closes once,
     * attempting cleanup after failure and preserving secondary failures as suppressed exceptions.
     *
     * @param write decoded text callback
     * @param flush flush callback
     * @param close cleanup callback
     * @return text adapter
     */
    public static OutputStream text(CheckedConsumer<String, IOException> write,
                                    CheckedRunnable<IOException> flush,
                                    CheckedRunnable<IOException> close) {
        return new TextOutput(write, NOOP, flush, close);
    }

    /**
     * Incrementally decode UTF-8 lines with their original terminators.
     *
     * @param writeLine callback receiving a delimiter-free line and LF, CR, CRLF, or an empty final terminator
     * @return line adapter
     */
    public static OutputStream lines(CheckedBiConsumer<String, String, IOException> writeLine) {
        return lines(writeLine, NOOP, NOOP);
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
        return lines((line, terminator) -> writeLine.accept(line));
    }

    /**
     * Incrementally decode UTF-8 lines with lifecycle callbacks.
     * Empty lines are delivered; empty input produces no line. Flushing retains incomplete UTF-8,
     * pending CR, and partial lines. Closing delivers final data, flushes, and closes once,
     * attempting cleanup after failure and preserving secondary failures as suppressed exceptions.
     *
     * @param writeLine callback receiving a delimiter-free line and LF, CR, CRLF, or an empty final terminator
     * @param flush flush callback
     * @param close cleanup callback
     * @return line adapter
     */
    public static OutputStream lines(CheckedBiConsumer<String, String, IOException> writeLine,
                                     CheckedRunnable<IOException> flush,
                                     CheckedRunnable<IOException> close) {
        LineWriter writer = new LineWriter(Objects.requireNonNull(writeLine));
        return new TextOutput(writer::write, writer::finish, flush, close);
    }

    /**
     * Transform UTF-8 lines before writing them with their original terminators.
     * Closing finalizes the adapter and flushes the borrowed destination.
     *
     * @param destination borrowed destination
     * @param transform line transformation
     * @return owned line adapter
     */
    public static OutputStream lines(OutputStream destination, Function<String, String> transform) {
        return lines(destination, line -> true, transform);
    }

    /**
     * Filter and transform UTF-8 lines before writing them with their original terminators.
     * Closing finalizes the adapter and flushes the borrowed destination.
     *
     * @param destination borrowed destination
     * @param filter line filter
     * @param transform line transformation
     * @return owned line adapter
     */
    public static OutputStream lines(OutputStream destination, Predicate<String> filter, Function<String, String> transform) {
        return ownedLines(borrowed(destination), filter, transform);
    }

    /**
     * Filter and transform UTF-8 lines before writing them with their original terminators.
     * Closing finalizes the adapter and closes the destination.
     *
     * @param destination owned destination
     * @param filter line filter
     * @param transform line transformation
     * @return owned line adapter
     */
    public static OutputStream ownedLines(OutputStream destination,
                                          Predicate<String> filter,
                                          Function<String, String> transform) {
        Objects.requireNonNull(destination);
        Objects.requireNonNull(filter);
        Objects.requireNonNull(transform);
        return lines((line, terminator) -> {
            if (filter.test(line)) {
                destination.write((transform.apply(line) + terminator).getBytes(StandardCharsets.UTF_8));
            }
        }, destination::flush, destination::close);
    }

    /**
     * Delegate writes to a callback and forward flush and close to the destination.
     *
     * @param writeBytes byte callback
     * @param destination stream to flush and close
     * @return delegating adapter
     */
    public static OutputStream delegate(ByteWriter writeBytes, OutputStream destination) {
        return delegate(writeBytes, destination::flush, destination::close);
    }

    /**
     * Delegate byte writes, flushes, and closure. Closing invokes the close callback once.
     * Callback invocations are serialized; unchecked I/O failures are reported as checked failures.
     *
     * @param writeBytes byte callback
     * @param flush flush callback
     * @param close close callback
     * @return delegating adapter
     */
    public static OutputStream delegate(ByteWriter writeBytes,
                                        CheckedRunnable<IOException> flush,
                                        CheckedRunnable<IOException> close) {
        return new DelegatingOutput(writeBytes, flush, close);
    }

    /**
     * Resolve a borrowed destination for each write or flush.
     * Closing the adapter flushes the selected destination and leaves it open.
     *
     * @param destination supplier of an already-open destination
     * @return forwarding adapter
     */
    public static OutputStream forwarding(Supplier<? extends OutputStream> destination) {
        Objects.requireNonNull(destination);
        CheckedRunnable<IOException> flush = () -> destination.get().flush();
        return delegate((bytes, offset, length) -> destination.get().write(bytes, offset, length), flush, flush);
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
        OutputStream stream;
        if (destination instanceof PrintStream) {
            stream = checked((PrintStream) destination);
        } else {
            stream = destination;
        }
        return delegate(stream::write, stream::flush, stream::flush);
    }

    /**
     * Bridge print stream error flags to checked I/O failures. Closing propagates to the destination.
     *
     * @param printStream owned print stream
     * @return checked adapter
     */
    public static OutputStream checked(PrintStream printStream) {
        Objects.requireNonNull(printStream);
        return delegate((bytes, offset, length) -> {
            printStream.write(bytes, offset, length);
            checkError(printStream);
        }, () -> {
            printStream.flush();
            checkError(printStream);
        }, () -> {
            printStream.close();
            checkError(printStream);
        });
    }

    /**
     * Propagate I/O failures as {@link UncheckedIOException}, closing the owned destination after a write or flush failure.
     * Closing propagates to the destination once. Cleanup failures are suppressed on the original failure.
     *
     * @param destination owned destination
     * @return unchecked adapter
     */
    public static OutputStream unchecked(OutputStream destination) {
        return new UncheckedOutputStream(Objects.requireNonNull(destination));
    }

    private static void checkError(PrintStream stream) throws IOException {
        if (stream.checkError()) {
            throw new IOException("Print stream destination failed");
        }
    }

    @SafeVarargs
    private static void complete(CheckedRunnable<IOException>... operations) throws IOException {
        Throwable failure = null;
        for (CheckedRunnable<IOException> operation : operations) {
            try {
                operation.run();
            } catch (IOException | RuntimeException | Error e) {
                Throwable cause = e instanceof UncheckedIOException ? e.getCause() : e;
                if (failure == null) {
                    failure = cause;
                } else if (failure != cause) {
                    failure.addSuppressed(cause);
                }
            }
        }
        if (failure instanceof IOException) {
            throw (IOException) failure;
        } else if (failure instanceof RuntimeException) {
            throw (RuntimeException) failure;
        } else if (failure instanceof Error) {
            throw (Error) failure;
        }
    }

    /**
     * A byte-range output callback.
     */
    @FunctionalInterface
    public interface ByteWriter {
        /**
         * Write a byte range.
         *
         * @param bytes source bytes
         * @param offset range offset
         * @param length range length
         * @throws IOException if writing fails
         */
        void write(byte[] bytes, int offset, int length) throws IOException;
    }

    private abstract static class OutputStreamAdapter extends OutputStream {
        private final CheckedRunnable<IOException> flush;
        private final CheckedRunnable<IOException> close;
        private boolean closed;

        OutputStreamAdapter(CheckedRunnable<IOException> flush, CheckedRunnable<IOException> close) {
            this.flush = Objects.requireNonNull(flush);
            this.close = Objects.requireNonNull(close);
        }

        @Override
        public final synchronized void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public final synchronized void write(byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (closed) {
                throw new IOException("Stream is closed");
            }
            try {
                writeBytes(bytes, offset, length);
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }

        @Override
        public final synchronized void flush() throws IOException {
            if (!closed) {
                flushDestination();
            }
        }

        @Override
        public final synchronized void close() throws IOException {
            if (!closed) {
                closed = true;
                complete(this::finish, close);
            }
        }

        abstract void writeBytes(byte[] bytes, int offset, int length) throws IOException;

        void finish() throws IOException {
        }

        final void flushDestination() throws IOException {
            try {
                flush.run();
            } catch (UncheckedIOException e) {
                throw e.getCause();
            }
        }
    }

    private static final class DelegatingOutput extends OutputStreamAdapter {
        private final ByteWriter write;

        DelegatingOutput(ByteWriter write, CheckedRunnable<IOException> flush, CheckedRunnable<IOException> close) {
            super(flush, close);
            this.write = Objects.requireNonNull(write);
        }

        @Override
        void writeBytes(byte[] bytes, int offset, int length) throws IOException {
            write.write(bytes, offset, length);
        }
    }

    private static final class TextOutput extends OutputStreamAdapter {
        private final CheckedConsumer<String, IOException> write;
        private final CheckedRunnable<IOException> finish;
        private CharsetDecoder decoder;
        private ByteBuffer bytes;
        private CharBuffer chars;

        TextOutput(CheckedConsumer<String, IOException> write,
                   CheckedRunnable<IOException> finish,
                   CheckedRunnable<IOException> flush,
                   CheckedRunnable<IOException> close) {
            super(flush, close);
            this.write = Objects.requireNonNull(write);
            this.finish = finish;
        }

        @Override
        void writeBytes(byte[] source, int offset, int length) throws IOException {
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
        void finish() throws IOException {
            complete(() -> {
                if (decoder != null) {
                    decode(true);
                }
            }, finish, this::flushDestination);
        }

        void initialize() {
            if (decoder == null) {
                decoder = StandardCharsets.UTF_8.newDecoder()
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

        private void emit() throws IOException {
            chars.flip();
            String text = chars.toString();
            chars.clear();
            if (!text.isEmpty()) {
                write.accept(text);
            }
        }
    }

    private static final class LineWriter {
        private final CheckedBiConsumer<String, String, IOException> write;
        private StringBuilder line;
        private boolean cr;

        LineWriter(CheckedBiConsumer<String, String, IOException> write) {
            this.write = write;
        }

        void write(String text) throws IOException {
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

        void finish() throws IOException {
            if (cr) {
                cr = false;
                emit("\r");
            } else if (line != null && line.length() > 0) {
                emit("");
            }
        }

        void emit(String terminator) throws IOException {
            String text = line == null ? "" : line.toString();
            if (line != null) {
                line.setLength(0);
            }
            write.accept(text, terminator);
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
                checkError();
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
                checkError();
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
                    checkError();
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
                    checkError();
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

        void checkError() throws IOException {
            if (destination instanceof PrintStream
                && ((PrintStream) destination).checkError()) {
                throw new IOException("Print stream destination failed");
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
