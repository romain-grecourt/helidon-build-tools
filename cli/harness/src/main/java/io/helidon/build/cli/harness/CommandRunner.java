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

import java.util.Objects;
import java.util.Properties;
import java.util.function.BiFunction;

import io.helidon.build.cli.harness.CommandParser.Resolver;
import io.helidon.build.common.Proxies;
import io.helidon.build.common.RequirementFailure;
import io.helidon.build.common.ansi.AnsiEscapes;
import io.helidon.build.common.ansi.AnsiException;
import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.Logger;

/**
 * Command runner.
 */
public final class CommandRunner {

    private final CommandRegistry registry;
    private final BiFunction<String, String, String> lookup;
    private final String[] args;

    private CommandRunner(Builder builder) {
        registry = Objects.requireNonNull(builder.registry, "registry is null");
        lookup = builder.lookup;
        args = Objects.requireNonNull(builder.args, "args is null").clone();
    }

    /**
     * Create a new builder.
     *
     * @return Builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Execute the command.
     *
     * @throws CommandFailedException if the command fails
     */
    public void execute() {
        var parser = new CommandParser(args);
        var internalOptions = new InternalOptions(lookup);
        String commandName = null;

        try {
            CommandModel command;
            Resolver resolver = null;
            CommandContext context;

            try {
                parser.parse();
                command = resolveCommand(parser);
                commandName = command.command().name();
                resolver = parser.parseCommand(command);
            } finally {
                Resolver globals = parser.globalResolver();
                GlobalOptions globalOptions = new GlobalOptions(globals.params());

                Properties properties = new Properties();
                properties.putAll(globals.properties());
                if (resolver != null) {
                    properties.putAll(resolver.properties());
                }

                context = new CommandContext(registry, internalOptions, globalOptions, properties, parser.commandName());

                // setup system properties
                for (String key : properties.stringPropertyNames()) {
                    System.setProperty(key, properties.getProperty(key));
                }

                // setup ANSI state
                if (globalOptions.plain() || internalOptions.richTextDisabled()) {
                    AnsiState.disable();
                }

                // setup logging level
                var logger = Logger.global();
                if (globalOptions.verbose()) {
                    logger.level(Logger.Level.VERBOSE);
                } else if (globalOptions.debug()) {
                    logger.level(Logger.Level.DEBUG);
                } else if (properties.containsKey(Logger.LEVEL_PROPERTY)) {
                    logger.level(Logger.Level.initial());
                }
            }

            Proxies.setProxyPropertiesFromEnv();
            command.createExecution(resolver).execute(context);
        } catch (CommandParserException ex) {
            String message = ex.getMessage();
            if (commandName != null) {
                message = String.format("%s%nSee '%s %s --help'", message, registry.cliName(), commandName);
            }
            throw new CommandFailedException(message, ex, false);
        } catch (CommandFailedException ex) {
            throw ex;
        } catch (AnsiException ex) {
            throw new CommandFailedException(AnsiEscapes.strip(ex.getMessage()), ex, false);
        } catch (RequirementFailure ex) {
            String message = ex.getMessage();
            var rendered = new AnsiException(ex, "$(red %s)", message);
            throw new CommandFailedException(message, rendered, false);
        } catch (Throwable failure) {
            String message = failure.getMessage();
            if (message == null && failure.getCause() != null) {
                message = failure.getCause().getMessage();
            }
            if (message == null) {
                message = "Unknown error";
            }
            boolean showStackTrace = parser.globalResolver().resolve(GlobalOptions.ERROR_FLAG_INFO);
            throw new CommandFailedException(message, failure, showStackTrace);
        }
    }

    private CommandModel resolveCommand(CommandParser parser) {
        String name = parser.commandName();
        if (name == null) {
            return new UsageCommand();
        }
        CommandModel command = registry.get(name).orElseThrow(() -> registry.commandNotFoundError(name));
        return parser.globalResolver().resolve(GlobalOptions.HELP_FLAG_INFO) ? new HelpCommand() : command;
    }

    /**
     * CommandRunner builder.
     */
    public static final class Builder {

        private String[] args = new String[0];
        private BiFunction<String, String, String> lookup = (name, defaultValue) -> defaultValue;
        private CommandRegistry registry;

        private Builder() {
        }

        /**
         * Set the raw command line arguments.
         *
         * @param args raw arguments
         * @return this builder
         */
        public Builder args(String... args) {
            this.args = Objects.requireNonNull(args);
            return this;
        }

        /**
         * Set the CLI class used to load the command registry.
         *
         * @param cliClass CLI class
         * @return this builder
         */
        public Builder cliClass(Class<?> cliClass) {
            this.registry = CommandRegistry.load(cliClass);
            return this;
        }

        /**
         * Set the internal option lookup.
         *
         * @param lookup function used to look up internal options
         * @return this builder
         */
        public Builder optionLookup(BiFunction<String, String, String> lookup) {
            this.lookup = Objects.requireNonNull(lookup);
            return this;
        }

        /**
         * Set the registry.
         *
         * @param registry registry
         * @return this builder
         */
        public Builder registry(CommandRegistry registry) {
            this.registry = Objects.requireNonNull(registry);
            return this;
        }

        /**
         * Build a command runner.
         *
         * @return CommandRunner
         */
        public CommandRunner build() {
            return new CommandRunner(this);
        }
    }
}
