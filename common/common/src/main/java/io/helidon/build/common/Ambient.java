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

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import io.helidon.build.common.Unchecked.CheckedRunnable;
import io.helidon.build.common.Unchecked.CheckedSupplier;

/**
 * An immutable set of bindings that can be scoped to the current thread.
 */
public final class Ambient {
    private static final ThreadLocal<Ambient> CURRENT = new ThreadLocal<>();
    private static final Ambient EMPTY = new Ambient(Map.of(), null);

    private final Map<Class<?>, Object> bindings;
    private final Ambient parent;

    private Ambient(Map<Class<?>, Object> bindings, Ambient parent) {
        this.bindings = bindings;
        this.parent = parent;
    }

    /**
     * Create a frame of bindings. The last compatible value takes precedence within the frame.
     *
     * @param values resolved values to bind
     * @return ambient bindings
     */
    public static Ambient of(Object... values) {
        Objects.requireNonNull(values);
        if (values.length == 0) {
            return EMPTY;
        }
        Map<Class<?>, Object> bindings = new LinkedHashMap<>();
        for (int i = values.length - 1; i >= 0; i--) {
            Object value = Objects.requireNonNull(values[i]);
            bindings.putIfAbsent(value.getClass(), value);
        }
        return new Ambient(Collections.unmodifiableMap(bindings), null);
    }

    /**
     * Get the bindings active on the calling thread.
     *
     * @return current ambient bindings
     */
    public static Ambient current() {
        return Objects.requireNonNullElse(CURRENT.get(), EMPTY);
    }

    /**
     * Run an action with the bindings added to the calling thread's scope.
     *
     * @param ambient bindings to install
     * @param action action to run
     * @param <E> failure type
     * @throws E if the action fails
     */
    public static <E extends Throwable> void runWith(Ambient ambient, CheckedRunnable<E> action) throws E {
        Objects.requireNonNull(action);
        callWith(ambient, () -> {
            action.run();
            return null;
        });
    }

    /**
     * Call a task with the bindings added to the calling thread's scope.
     *
     * @param ambient bindings to install
     * @param task task to call
     * @param <T> result type
     * @param <E> failure type
     * @return the task's result, which may be {@code null} for a void callback
     * @throws E if the task fails
     */
    public static <T, E extends Throwable> T callWith(Ambient ambient, CheckedSupplier<T, E> task) throws E {
        Objects.requireNonNull(ambient);
        Objects.requireNonNull(task);
        Ambient previous = CURRENT.get();
        CURRENT.set(ambient.withParent(previous));
        try {
            return task.get();
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    /**
     * Find the nearest binding compatible with the given type.
     *
     * @param type requested type
     * @param <T> requested value type
     * @return selected value, if bound
     */
    public <T> Optional<T> get(Class<T> type) {
        Objects.requireNonNull(type);
        for (Ambient frame = this; frame != null; frame = frame.parent) {
            for (Object value : frame.bindings.values()) {
                if (type.isInstance(value)) {
                    return Optional.of(type.cast(value));
                }
            }
        }
        return Optional.empty();
    }

    private Ambient withParent(Ambient outer) {
        if (outer == null || outer == this) {
            return this;
        }
        if (this == EMPTY) {
            return outer;
        }
        return new Ambient(bindings, parent == null ? outer : parent.withParent(outer));
    }
}
