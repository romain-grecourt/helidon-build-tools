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

final class ConsoleInput implements Console.Input {
    private final InputStream source;
    private final byte[] pending = new byte[8192];
    private int head;
    private int size;
    private boolean eof;
    private boolean requested;
    private boolean started;
    private boolean skipLf;
    private IOException failure;
    private Session consumer;
    private final Deque<Session> consumers = new ArrayDeque<>();
    private final InputStream raw = new InputStream() {
        @Override
        public int read() throws IOException {
            try (InputStream session = openStream()) {
                return session.read();
            }
        }

        @Override
        public int read(byte[] bytes, int offset, int length) throws IOException {
            try (InputStream session = openStream()) {
                return session.read(bytes, offset, length);
            }
        }
    };

    ConsoleInput(InputStream source) {
        this.source = Objects.requireNonNull(source);
    }

    @Override
    public InputStream raw() {
        return raw;
    }

    @Override
    public String readLine() throws IOException {
        try (InputStream input = openStream()) {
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
    public synchronized InputStream openStream() {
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
        byte[] bytes = new byte[pending.length];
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
                    failure = e instanceof IOException ? (IOException) e : new IOException("Console input failed", e);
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
            return ConsoleInput.this.read(this, bytes, offset, length);
        }

        @Override
        public void close() {
            synchronized (ConsoleInput.this) {
                if (!closed) {
                    closed = true;
                    consumers.remove(this);
                    if (consumer == this) {
                        consumer = consumers.peekFirst();
                        requested = false;
                    }
                    ConsoleInput.this.notifyAll();
                }
            }
        }
    }
}
