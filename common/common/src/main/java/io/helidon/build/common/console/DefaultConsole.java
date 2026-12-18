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

final class DefaultConsole implements Console {
    static final Console QUIET = Console.builder().build();

    private final Console.Input input;
    private final Console.Output output;
    private final Console.Output error;

    DefaultConsole(Console.Input input, Console.Output output, Console.Output error) {
        this.input = input;
        this.output = output;
        this.error = error;
    }

    @Override
    public Console.Input in() {
        return input;
    }

    @Override
    public Console.Output out() {
        return output;
    }

    @Override
    public Console.Output err() {
        return error;
    }
}
