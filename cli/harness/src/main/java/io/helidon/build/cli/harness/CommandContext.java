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

package io.helidon.build.cli.harness;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.stream.Collectors;

/**
 * The command context.
 */
public final class CommandContext {

    private final CommandRegistry registry;
    private final Properties properties;
    private final InternalOptions internalOptions;
    private final GlobalOptions globalOptions;
    private final String requestedCommandName;

    CommandContext(CommandRegistry registry,
                   InternalOptions internalOptions,
                   GlobalOptions globalOptions,
                   Properties properties,
                   String requestedCommandName) {
        this.registry = registry;
        this.internalOptions = internalOptions;
        this.globalOptions = globalOptions;
        this.properties = properties;
        this.requestedCommandName = requestedCommandName;
    }

    /**
     * Get the CLI name.
     *
     * @return CLI name, never {@code null}
     */
    public String cliName() {
        return registry.cliName();
    }

    /**
     * Get the CLI description.
     *
     * @return CLI description, never {@code null}
     */
    public String cliDescription() {
        return registry.cliDescription();
    }

    /**
     * Get the internal options.
     *
     * @return InternalOptions, never {@code null}
     */
    @SuppressWarnings("unused")
    public InternalOptions internalOptions() {
        return internalOptions;
    }

    /**
     * Get the global options.
     *
     * @return GlobalOptions, never {@code null}
     */
    public GlobalOptions globalOptions() {
        return globalOptions;
    }

    /**
     * Get a command model by name.
     *
     * @param name command name
     * @return optional of command model, never {@code null}
     */
    public Optional<CommandModel> command(String name) {
        return registry.get(name);
    }

    /**
     * Get all commands.
     *
     * @return collection of command models, never {@code null}
     */
    public Collection<CommandModel> allCommands() {
        return registry.all();
    }

    /**
     * Get the command name supplied in the arguments.
     *
     * @return command name, or {@code null} if no command name was supplied
     */
    String requestedCommandName() {
        return requestedCommandName;
    }

    /**
     * Get the parsed properties.
     *
     * @return properties, never {@code null}
     */
    public Properties properties() {
        return properties;
    }

    /**
     * Returns the parsed properties as a list of {@code -Dkey=value} arguments.
     *
     * @param mapEmptyValuesToTrue If {@code true}, any empty value will be mapped to {@code "true"}.
     * @return The arguments.
     */
    public List<String> propertyArgs(boolean mapEmptyValuesToTrue) {
        return properties.entrySet()
                         .stream()
                         .map(e -> {
                             String value = e.getValue().toString();
                             if (mapEmptyValuesToTrue && value.isEmpty()) {
                                 value = "true";
                             }
                             return "-D" + e.getKey() + "=" + value;
                         })
                         .collect(Collectors.toList());
    }

    /**
     * Create a failure for an unknown command.
     *
     * @param command command name
     * @return command failure
     */
    CommandFailedException commandNotFoundError(String command) {
        return registry.commandNotFoundError(command);
    }
}
