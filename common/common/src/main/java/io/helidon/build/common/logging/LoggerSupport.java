/*
 * Copyright (c) 2020, 2026 Oracle and/or its affiliates.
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
package io.helidon.build.common.logging;

import java.util.ArrayDeque;
import java.util.Deque;

import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.Logger.Recorder;

/**
 * Shared thread-local recording support for logger implementations.
 */
final class LoggerSupport {

    private static final ThreadLocal<Deque<Holder>> THREAD_LOCAL = ThreadLocal.withInitial(ArrayDeque::new);

    private LoggerSupport() {
    }

    static void record(Level level, String message) {
        Holder holder = THREAD_LOCAL.get().peek();
        if (holder != null) {
            if (level.ordinal() >= holder.recorder.level().ordinal()) {
                holder.recorder.addEntry(message);
            }
        }
    }

    static Level recordLevel() {
        Holder holder = THREAD_LOCAL.get().peek();
        return holder != null ? holder.recorder.level() : null;
    }

    static void start(Recorder recorder) {
        THREAD_LOCAL.get().push(new Holder(recorder));
    }

    static void stop(Recorder recorder) {
        Deque<Holder> stack = THREAD_LOCAL.get();
        Holder actual = stack.peek();
        if (actual == null) {
            throw new IllegalStateException("Stack is empty");
        }
        if (!actual.recorder.equals(recorder)) {
            throw new IllegalStateException("Recorder mismatch");
        }
        stack.pop();
    }

    private static final class Holder {
        private final Recorder recorder;

        Holder(Recorder recorder) {
            this.recorder = recorder;
        }
    }
}
