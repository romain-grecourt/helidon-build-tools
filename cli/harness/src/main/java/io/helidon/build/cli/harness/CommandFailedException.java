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
package io.helidon.build.cli.harness;

/**
 * A command failure carrying its diagnostic and how to report the original cause.
 */
public final class CommandFailedException extends RuntimeException {
    private static final long serialVersionUID = 1L;

    private final boolean showStackTrace;

    CommandFailedException(String message, Throwable cause, boolean showStackTrace) {
        super(message, cause);
        this.showStackTrace = showStackTrace;
    }

    /**
     * Whether to print the original cause's stack trace.
     *
     * @return whether the stack trace was requested for this failure
     */
    public boolean showStackTrace() {
        return showStackTrace;
    }
}
