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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * A thread-bound value with a shared lazy fallback.
 *
 * @param <T> value type
 */
public final class Ambient<T> {
    private final ThreadLocal<Deque<Binding<T>>> bindings;

    /**
     * Create an ambient value. The fallback is initialized on first use.
     *
     * @param fallback supplier of the shared fallback
     */
    public Ambient(Supplier<T> fallback) {
        LazyValue<T> initial = new LazyValue<>(Objects.requireNonNull(fallback));
        bindings = ThreadLocal.withInitial(() -> {
            Deque<Binding<T>> stack = new ArrayDeque<>();
            stack.push(new Binding<>(this, initial.get()));
            return stack;
        });
    }

    /**
     * Get the value bound to this thread, or the shared fallback.
     *
     * @return current value
     */
    public T current() {
        return bindings.get().getFirst().value();
    }

    /**
     * Bind a value to this thread until the returned binding is closed.
     *
     * @param value value to bind
     * @return binding for the value
     */
    public Binding<T> bind(T value) {
        Binding<T> binding = new Binding<>(this, value);
        bindings.get().push(binding);
        return binding;
    }

    /**
     * A thread-confined binding.
     *
     * @param <T> value type
     */
    public static final class Binding<T> implements AutoCloseable {
        private final Ambient<T> ambient;
        private final T value;
        private boolean closed;

        private Binding(Ambient<T> ambient, T value) {
            this.ambient = ambient;
            this.value = Objects.requireNonNull(value);
        }

        /**
         * Get the value captured when this binding opened.
         *
         * @return bound value
         */
        public T value() {
            return value;
        }

        @Override
        public void close() {
            if (closed) {
                throw new IllegalStateException("Already closed");
            }
            Deque<Binding<T>> stack = ambient.bindings.get();
            if (stack.getFirst() != this) {
                throw new IllegalStateException("Scope mismatch");
            }
            //noinspection resource
            stack.removeFirst();
            closed = true;
            if (stack.size() == 1) {
                ambient.bindings.remove();
            }
        }
    }
}
