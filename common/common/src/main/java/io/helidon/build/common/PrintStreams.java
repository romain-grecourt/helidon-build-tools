/*
 * Copyright (c) 2021, 2026 Oracle and/or its affiliates.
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

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.Charset;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * {@link PrintStreams} utility.
 */
public final class PrintStreams {

    /**
     * {@code stdout}.
     */
    public static final PrintStream STDOUT = FastPrintStream.ENABLED
            ? new FastPrintStream(FileDescriptor.out, standardCharset("stdout.encoding"))
            : System.out;

    /**
     * {@code stderr}.
     */
    public static final PrintStream STDERR = FastPrintStream.ENABLED
            ? new FastPrintStream(FileDescriptor.err, standardCharset("stderr.encoding"))
            : System.err;

    /**
     * Ignores everything.
     */
    public static final PrintStream DEVNULL = new PrintStream(OutputStream.nullOutputStream());

    private static final String EOL = System.lineSeparator();

    private PrintStreams() {
    }

    /**
     * Adapt an owned producer to a UTF-8 print stream for an external API.
     * Closing finalizes the print encoder and closes the supplied producer. I/O failures are propagated as
     * {@link UncheckedIOException}, with producer cleanup attempted even when writing or flushing fails.
     *
     * @param producer owned producer
     * @return print stream, which the caller must close
     */
    public static PrintStream unchecked(OutputStream producer) {
        return new UncheckedPrintStream(OutputStreams.unchecked(producer));
    }

    /**
     * Create a UTF-8 print stream that resolves a borrowed destination for each write or flush.
     * Closing the print stream flushes the selected destination and leaves it open.
     *
     * @param destination supplier of an already-open destination
     * @return forwarding print stream
     */
    public static PrintStream forwarding(Supplier<? extends OutputStream> destination) {
        return unchecked(OutputStreams.forwarding(destination));
    }

    /**
     * Create a new delegate print stream with auto-flush.
     *
     * @param delegate print stream
     * @return created print stream
     */
    public static PrintStream autoFlush(PrintStream delegate) {
        return delegate(s -> {
            delegate.print(s);
            delegate.flush();
        }, delegate::flush);
    }

    /**
     * Create a new delegate print stream.
     *
     * @param print callback used to implement {@link PrintStream#print(String)}
     * @param flush callback used to implement {@link PrintStream#flush()}
     * @return created print stream
     */
    public static PrintStream delegate(Consumer<String> print, Runnable flush) {
        return new FunctionalPrintStream(print, flush);
    }

    /**
     * Create a new print stream that observes the invocations to {@link PrintStream#print(String)}.
     *
     * @param delegate the print stream to observe
     * @param consumer function observer function.
     * @return created print stream
     */
    public static PrintStream accept(PrintStream delegate, Consumer<String> consumer) {
        return new ObservedPrintStream(delegate, consumer);
    }

    private static Charset standardCharset(String property) {
        String encoding = System.getProperty(property, System.getProperty("sun." + property));
        if (encoding != null) {
            try {
                return Charset.forName(encoding);
            } catch (IllegalArgumentException ignored) {
                // use the platform default
            }
        }
        return Charset.defaultCharset();
    }

    /**
     * Base {@link PrintStream} adapter.
     * It is based on {@link OutputStream#nullOutputStream()} and relies on the following abstract methods:
     * <ul>
     *     <li>{@link #print(String)}</li>
     *     <li>{@link #flush()}</li>
     * </ul>
     */
    @SuppressWarnings("UnnecessaryCallToStringValueOf")
    private abstract static class PrintStreamAdapter extends PrintStream {

        private final OutputStream bytes = OutputStreams.text(this::print, this::flush);

        private PrintStreamAdapter() {
            super(OutputStream.nullOutputStream());
        }

        @Override
        public void write(int value) {
            try {
                bytes.write(value);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void write(byte[] source, int offset, int length) {
            try {
                bytes.write(source, offset, length);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public void close() {
            try {
                bytes.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public abstract void print(String s);

        @Override
        public abstract void flush();

        @Override
        public void println() {
            print(EOL);
        }

        @Override
        public void println(String s) {
            print(s + EOL);
        }

        @Override
        public void print(boolean x) {
            print(String.valueOf(x));
        }

        @Override
        public void print(char x) {
            print(String.valueOf(x));
        }

        @Override
        public void print(int x) {
            print(String.valueOf(x));
        }

        @Override
        public void print(long x) {
            print(String.valueOf(x));
        }

        @Override
        public void print(float x) {
            print(String.valueOf(x));
        }

        @Override
        public void print(double x) {
            print(String.valueOf(x));
        }

        @Override
        public void print(char[] x) {
            print(String.valueOf(x));
        }

        @Override
        public void print(Object x) {
            print(String.valueOf(x));
        }

        @Override
        public void println(boolean x) {
            println(String.valueOf(x));
        }

        @Override
        public void println(char x) {
            println(String.valueOf(x));
        }

        @Override
        public void println(int x) {
            println(String.valueOf(x));
        }

        @Override
        public void println(long x) {
            println(String.valueOf(x));
        }

        @Override
        public void println(float x) {
            println(String.valueOf(x));
        }

        @Override
        public void println(double x) {
            println(String.valueOf(x));
        }

        @Override
        public void println(char[] x) {
            println(String.valueOf(x));
        }

        @Override
        public void println(Object x) {
            println(String.valueOf(x));
        }

        @Override
        public PrintStream printf(String format, Object... args) {
            return format(format, args);
        }

        @Override
        public PrintStream printf(Locale l, String format, Object... args) {
            return format(l, format, args);
        }

        @Override
        public PrintStream format(String format, Object... args) {
            return super.format(format, args);
        }

        @Override
        public PrintStream format(Locale l, String format, Object... args) {
            return super.format(l, format, args);
        }
    }

    private static final class ObservedPrintStream extends PrintStreamAdapter {

        private final PrintStream delegate;
        private final Consumer<String> consumer;

        ObservedPrintStream(PrintStream delegate, Consumer<String> consumer) {
            this.delegate = delegate;
            this.consumer = consumer;
        }

        @Override
        public void print(String s) {
            if (s != null && !s.isEmpty()) {
                delegate.print(s);
                consumer.accept(s);
            }
        }

        @Override
        public void flush() {
            delegate.flush();
        }
    }

    private static final class FunctionalPrintStream extends PrintStreamAdapter {

        private final Consumer<String> print;
        private final Runnable flush;

        FunctionalPrintStream(Consumer<String> print, Runnable flush) {
            this.print = Objects.requireNonNull(print);
            this.flush = Objects.requireNonNull(flush);
        }

        @Override
        public void print(String s) {
            if (s != null && !s.isEmpty()) {
                print.accept(s);
            }
        }

        @Override
        public void flush() {
            flush.run();
        }
    }

    private static final class UncheckedPrintStream extends PrintStream {
        private final OutputStream producer;

        private UncheckedPrintStream(OutputStream producer) {
            super(producer, false, UTF_8);
            this.producer = producer;
        }

        @Override
        public void close() {
            try (OutputStream ignored = producer) {
                super.close();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    private static final class FastPrintStream extends PrintStream {
        private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("io.helidon.build.fast.streams", "true"));

        FastPrintStream(FileDescriptor desc, Charset charset) {
            super(new FileOutputStream(desc), false, charset);
        }
    }
}
