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
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetDecoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Incrementally decodes UTF-8 bytes, retaining incomplete characters across writes and flushes.
 */
public abstract class TextOutputStream extends OutputStream {
    private final CharsetDecoder decoder = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE);
    private final ByteBuffer bytes = ByteBuffer.allocate(8192);
    private final CharBuffer chars = CharBuffer.allocate(8192);
    private boolean closed;

    /**
     * Create a UTF-8 text sink.
     */
    protected TextOutputStream() {
    }

    /**
     * Consume decoded characters.
     *
     * @param text text
     * @throws IOException if the destination fails
     */
    protected abstract void writeText(String text) throws IOException;

    /**
     * Finalize a producer after the decoder reaches EOF.
     *
     * @throws IOException if finalization fails
     */
    protected void finish() throws IOException {
    }

    @Override
    public synchronized void write(int value) throws IOException {
        ensureOpen();
        bytes.put((byte) value);
        decode(false);
    }

    @Override
    public synchronized void write(byte[] source, int offset, int length) throws IOException {
        Objects.checkFromIndexSize(offset, length, source.length);
        ensureOpen();
        while (length > 0) {
            int count = Math.min(length, bytes.remaining());
            bytes.put(source, offset, count);
            offset += count;
            length -= count;
            decode(false);
        }
    }

    @Override
    public synchronized void close() throws IOException {
        if (!closed) {
            closed = true;
            decode(true);
            finish();
            flush();
        }
    }

    private void decode(boolean end) throws IOException {
        bytes.flip();
        while (true) {
            CoderResult result = decoder.decode(bytes, chars, end);
            emit();
            if (!result.isOverflow()) {
                break;
            }
        }
        bytes.compact();
        if (end) {
            while (decoder.flush(chars).isOverflow()) {
                emit();
            }
            emit();
        }
    }

    private void emit() throws IOException {
        chars.flip();
        if (chars.hasRemaining()) {
            writeText(chars.toString());
        }
        chars.clear();
    }

    private void ensureOpen() throws IOException {
        if (closed) {
            throw new IOException("Producer is closed");
        }
    }
}
