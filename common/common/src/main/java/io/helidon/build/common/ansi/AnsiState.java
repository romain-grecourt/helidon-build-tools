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

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Process-wide ANSI rendering policy.
 */
public final class AnsiState {
    /**
     * System property controlling process ANSI output.
     */
    public static final String PROPERTY = "io.helidon.build.ansi";

    private static final String LEGACY_PROPERTY = "jansi.force";
    private static final AtomicInteger ANSI = new AtomicInteger();

    private AnsiState() {
    }

    /**
     * Enable ANSI rendering.
     */
    public static void enable() {
        ANSI.set(1);
    }

    /**
     * Disable ANSI rendering.
     */
    public static void disable() {
        ANSI.set(2);
    }

    /**
     * Resolve ANSI mode again on the next access.
     */
    public static void reset() {
        ANSI.set(0);
    }

    /**
     * Get the current process ANSI mode.
     *
     * @return whether ANSI rendering is enabled
     */
    public static boolean enabled() {
        int state = ANSI.get();
        if (state == 0) {
            boolean resolved = "true".equalsIgnoreCase(System.getProperty(LEGACY_PROPERTY));
            if (!resolved) {
                String configured = System.getProperty(PROPERTY);
                resolved = "true".equalsIgnoreCase(configured);
                if (!resolved) {
                    if (!"false".equalsIgnoreCase(configured)) {
                        // ANSI is not explicitly configured
                        // enable it if the system console is interactive
                        resolved = System.console() != null;
                    }
                }
            }
            int configuredState = resolved ? 1 : 2;
            int currentState = ANSI.compareAndExchange(0, configuredState);
            state = currentState == 0 ? configuredState : currentState;
        }
        return state == 1;
    }

    /**
     * Create JVM arguments that apply the resolved ANSI mode in a child process.
     *
     * @param enabled effective ANSI mode
     * @return property arguments
     */
    public static List<String> childArguments(boolean enabled) {
        return List.of("-D" + PROPERTY + "=" + enabled, "-D" + LEGACY_PROPERTY + "=" + enabled);
    }
}
