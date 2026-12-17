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

import io.helidon.build.common.LazyValue;

final class DefaultConsole implements Console {
    private static final LazyValue<Console> QUIET = new LazyValue<>(() -> Console.builder().build());

    private final ConsoleInput input;
    private final ConsoleOutput output;
    private final ConsoleOutput error;

    static Console quiet() {
        return QUIET.get();
    }

    DefaultConsole(ConsoleInput input, ConsoleOutput output, ConsoleOutput error) {
        this.input = input;
        this.output = output;
        this.error = error;
    }

    @Override
    public ConsoleInput in() {
        return input;
    }

    @Override
    public ConsoleOutput out() {
        return output;
    }

    @Override
    public ConsoleOutput err() {
        return error;
    }
}
