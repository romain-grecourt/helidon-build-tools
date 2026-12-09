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

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;

/**
 * Coordinated, borrowed input.
 * Implementations are controlled by this package; use the builder to adapt streams and readers.
 */
public abstract class ConsoleInput {
    ConsoleInput() {
    }

    ConsoleInput unwrap() {
        return this;
    }

    static ConsoleInput create(InputStream source) {
        return new CoordinatedInput(source);
    }

    static ConsoleInput create(InputStream source, boolean inheritable) {
        return new CoordinatedInput(source, inheritable);
    }

    /**
     * Get input that is already exhausted and needs no source reads.
     *
     * @return empty input
     */
    public static ConsoleInput empty() {
        return new CoordinatedInput();
    }

    /**
     * Test whether child processes may inherit this input directly.
     * Untouched global input is inheritable; acquiring any consumer permanently disables inheritance.
     * Explicitly supplied input is not inheritable by default.
     * This non-blocking query performs no reads and starts no helper threads.
     *
     * @return whether native input may be inherited
     */
    public boolean inheritable() {
        return false;
    }

    /**
     * Test whether EOF is known and no buffered bytes remain.
     * Unknown EOF and input failures do not count as exhaustion.
     * This non-blocking query performs no reads and starts no helper threads.
     *
     * @return whether input is known to be exhausted
     */
    public boolean exhausted() {
        return false;
    }

    /**
     * Read one byte from the same coordinated source and pending bytes as {@link #readLine()}.
     *
     * @return unsigned byte, or -1 at EOF
     * @throws IOException if input fails
     */
    public abstract int read() throws IOException;

    /**
     * Read bytes from the coordinated source, acquiring ownership for this operation.
     *
     * @param bytes destination
     * @param offset first destination byte
     * @param length maximum byte count
     * @return byte count, or -1 at EOF
     * @throws IOException if input fails
     */
    public abstract int read(byte[] bytes, int offset, int length) throws IOException;

    /**
     * Read a UTF-8 line without its CR, LF, or CRLF terminator.
     *
     * @return line, or null at EOF
     * @throws IOException if input fails
     */
    public abstract String readLine() throws IOException;

    /**
     * Acquire exclusive consumption until the stream is closed.
     * Closing releases ownership without closing the borrowed source.
     *
     * @return owned consumer session
     */
    public abstract InputStream stream();

    private static final class CoordinatedInput extends ConsoleInput {
        private static final int BUFFER_SIZE = 8192;
        private final InputStream source;
        private boolean inheritable;
        private byte[] pending;
        private int head;
        private int size;
        private boolean eof;
        private boolean requested;
        private boolean started;
        private boolean skipLf;
        private IOException failure;
        private Session consumer;
        private Deque<Session> consumers;

        CoordinatedInput(InputStream source) {
            this(source, false);
        }

        CoordinatedInput(InputStream source, boolean inheritable) {
            this.source = Objects.requireNonNull(source);
            this.inheritable = inheritable;
        }

        private CoordinatedInput() {
            this(InputStream.nullInputStream());
            eof = true;
        }

        @Override
        public synchronized boolean inheritable() {
            return inheritable;
        }

        @Override
        public synchronized boolean exhausted() {
            return eof && size == 0 && failure == null;
        }

        @Override
        public int read() throws IOException {
            try (InputStream session = stream()) {
                return session.read();
            }
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            try (InputStream session = stream()) {
                return session.read(bytes, offset, length);
            }
        }

        @Override
        public String readLine() throws IOException {
            try (InputStream input = stream()) {
                ByteArrayOutputStream line = new ByteArrayOutputStream();
                int ch;
                while ((ch = input.read()) >= 0) {
                    if (ch == '\r') {
                        synchronized (this) {
                            skipLf = true;
                        }
                        break;
                    }
                    if (ch == '\n') {
                        break;
                    }
                    line.write(ch);
                }
                return ch < 0 && line.size() == 0 ? null : line.toString(StandardCharsets.UTF_8);
            }
        }

        @Override
        public synchronized InputStream stream() {
            inheritable = false;
            if (consumers == null) {
                consumers = new ArrayDeque<>();
            }
            Session session = new Session();
            consumers.addLast(session);
            if (consumer == null) {
                consumer = session;
            }
            return session;
        }

        private synchronized int read(Session session, byte[] bytes, int offset, int length) throws IOException {
            Objects.checkFromIndexSize(offset, length, bytes.length);
            if (length == 0) {
                return 0;
            }
            while (true) {
                if (session.closed) {
                    throw new InterruptedIOException("Console input consumer released");
                }
                if (consumer != session) {
                    awaitInput(session, true);
                    continue;
                }
                if (size > 0) {
                    if (skipLf) {
                        skipLf = false;
                        if (pending[head] == '\n') {
                            head = (head + 1) % pending.length;
                            size--;
                            continue;
                        }
                    }
                    int count = Math.min(length, Math.min(size, pending.length - head));
                    System.arraycopy(pending, head, bytes, offset, count);
                    head = (head + count) % pending.length;
                    size -= count;
                    return count;
                }
                if (failure != null) {
                    throw failure;
                }
                if (eof) {
                    return -1;
                }
                requested = true;
                if (!started) {
                    started = true;
                    pending = new byte[BUFFER_SIZE];
                    Thread reader = new Thread(this::pump, "console-input");
                    reader.setDaemon(true);
                    reader.start();
                }
                notifyAll();
                awaitInput(session, false);
            }
        }

        private void awaitInput(Session session, boolean ownership) throws InterruptedIOException {
            try {
                while (!session.closed && (consumer != session || (!ownership && size == 0 && !eof && failure == null))) {
                    wait();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new InterruptedIOException("Interrupted reading console input");
            }
        }

        private void pump() {
            byte[] bytes = new byte[BUFFER_SIZE];
            while (true) {
                synchronized (this) {
                    while (!requested || consumer == null || size != 0) {
                        try {
                            wait();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return;
                        }
                    }
                    requested = false;
                }
                int count;
                try {
                    count = source.read(bytes);
                } catch (IOException | RuntimeException e) {
                    synchronized (this) {
                        if (e instanceof IOException) {
                            failure = (IOException) e;
                        } else {
                            failure = new IOException("Console input failed", e);
                        }
                        notifyAll();
                    }
                    return;
                }
                synchronized (this) {
                    if (count < 0) {
                        eof = true;
                        notifyAll();
                        return;
                    }
                    System.arraycopy(bytes, 0, pending, 0, count);
                    head = 0;
                    size = count;
                    notifyAll();
                }
            }
        }

        private final class Session extends InputStream {
            private volatile boolean closed;

            @Override
            public int read() throws IOException {
                byte[] single = new byte[1];
                return read(single, 0, 1) < 0 ? -1 : single[0] & 0xff;
            }

            @Override
            public int read(byte[] bytes, int offset, int length) throws IOException {
                return CoordinatedInput.this.read(this, bytes, offset, length);
            }

            @Override
            public void close() {
                synchronized (CoordinatedInput.this) {
                    if (!closed) {
                        closed = true;
                        consumers.remove(this);
                        if (consumer == this) {
                            consumer = consumers.peekFirst();
                            requested = false;
                        }
                        CoordinatedInput.this.notifyAll();
                    }
                }
            }
        }
    }
}
