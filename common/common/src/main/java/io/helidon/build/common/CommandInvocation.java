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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static java.util.Objects.requireNonNull;

/**
 * Configures a command to run in a subprocess.
 */
public final class CommandInvocation extends ProcessInvocation<CommandInvocation> {
    private final List<String> command;

    private CommandInvocation(List<String> command) {
        if (command.isEmpty()) {
            throw new IllegalArgumentException("Missing executable");
        }
        this.command = List.copyOf(command);
    }

    /**
     * Create a command invocation from individual arguments.
     *
     * @param command executable followed by arguments
     * @return command invocation
     */
    public static CommandInvocation create(String... command) {
        return create(List.of(command));
    }

    /**
     * Create a command invocation from a list of arguments.
     *
     * @param command executable followed by arguments
     * @return command invocation
     */
    public static CommandInvocation create(List<String> command) {
        return new CommandInvocation(requireNonNull(command));
    }

    @Override
    protected CommandInvocation self() {
        return this;
    }

    @Override
    protected List<String> prepare(Map<String, String> environment) {
        List<String> tokens = new ArrayList<>(command);
        tokens.addAll(arguments());
        return tokens;
    }
}
