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
package io.helidon.build.common.ansi;

import java.util.concurrent.atomic.AtomicInteger;

import io.helidon.build.common.Ambient;

/**
 * ANSI rendering policy selected by the calling thread's ambient bindings.
 */
public final class AnsiState {
    /**
     * System property controlling process ANSI output.
     */
    public static final String PROPERTY = "io.helidon.build.ansi";

    private static final int AUTO = 0;
    private static final int ENABLED = 1;
    private static final int DISABLED = 2;
    private static final AnsiState FALLBACK = create();

    private final AtomicInteger mode;

    private AnsiState(int mode) {
        this.mode = new AtomicInteger(mode);
    }

    /**
     * Create an ANSI state that detects the configured mode on first use.
     *
     * @return ANSI state
     */
    public static AnsiState create() {
        return new AnsiState(AUTO);
    }

    /**
     * Create an ANSI state with an explicit initial mode.
     *
     * @param enabled whether ANSI is initially enabled
     * @return ANSI state
     */
    public static AnsiState create(boolean enabled) {
        return new AnsiState(enabled ? ENABLED : DISABLED);
    }

    /**
     * Get the active ANSI state for use in an ambient binding.
     *
     * @return bound state or the process fallback
     */
    public static AnsiState current() {
        return Ambient.current().get(AnsiState.class).orElse(FALLBACK);
    }

    /**
     * Create an independent copy of this state and its current mode.
     *
     * @return copied ANSI state
     */
    public AnsiState copy() {
        return new AnsiState(mode.get());
    }

    /**
     * Enable ANSI rendering in the active state.
     */
    public static void enable() {
        current().mode.set(ENABLED);
    }

    /**
     * Disable ANSI rendering in the active state.
     */
    public static void disable() {
        current().mode.set(DISABLED);
    }

    /**
     * Resolve the active ANSI mode again on the next access.
     */
    public static void reset() {
        current().mode.set(AUTO);
    }

    /**
     * Get the active ANSI mode.
     *
     * @return whether ANSI rendering is enabled
     */
    public static boolean enabled() {
        return current().resolve();
    }

    private boolean resolve() {
        int state = mode.get();
        if (state == AUTO) {
            int configured = detect() ? ENABLED : DISABLED;
            int previous = mode.compareAndExchange(AUTO, configured);
            state = previous == AUTO ? configured : previous;
        }
        return state == ENABLED;
    }

    private static boolean detect() {
        if ("true".equalsIgnoreCase(System.getProperty("jansi.force"))) {
            return true;
        }
        String configured = System.getProperty(PROPERTY);
        if ("true".equalsIgnoreCase(configured)) {
            return true;
        }
        return !"false".equalsIgnoreCase(configured) && System.console() != null;
    }
}
