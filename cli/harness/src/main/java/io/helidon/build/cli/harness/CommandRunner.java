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

import io.helidon.build.cli.harness.CommandContext.ExitAction;
import io.helidon.build.cli.harness.CommandParser.CommandParserException;
import io.helidon.build.common.Proxies;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;

/**
 * Command runner.
 */
public final class CommandRunner {

    private final CommandParser parser;
    private final CommandContext context;
    private CommandModel resolvedCommand;
    private CommandParser.Resolver commandResolver;
    private CommandParserException commandError;
    private boolean initialized;

    /**
     * Create a new instance.
     *
     * @param context command context
     * @param args    raw arguments
     */
    CommandRunner(CommandContext context, String[] args) {
        this.context = Objects.requireNonNull(context, "context is null");
        this.parser = CommandParser.create(args == null ? new String[0] : args);
        this.context.parser(parser);
    }

    /**
     * Initialize the proxy configuration.
     *
     * @return this runner
     */
    public CommandRunner initProxy() {
        initializeOutput();
        try (Console.Binding ignored = Console.bind(context.console());
             Logger.Binding logging = Logger.bind(context.logger())) {
            Proxies.setProxyPropertiesFromEnv();
        }
        return this;
    }

    /**
     * Execute the command.
     *
     * @return this runner
     */
    public ExitAction execute() {
        initializeOutput();
        try (Console.Binding ignored = Console.bind(context.console());
             Logger.Binding logging = Logger.bind(context.logger())) {
            parser.error().ifPresentOrElse(context::error, this::doExecute);
        }
        return context.exitAction();
    }

    private void initializeOutput() {
        if (!initialized) {
            initialized = true;
            resolvedCommand = parser.commandName().isEmpty() ? new UsageCommand()
                    : parser.commandName().flatMap(context::command).map(this::mapHelp).orElse(null);
            if (resolvedCommand != null) {
                try {
                    commandResolver = parser.parseCommand(resolvedCommand);
                    context.properties().putAll(commandResolver.properties());
                } catch (CommandParserException e) {
                    commandError = e;
                }
            }
            context.initializeOutput();
        }
    }

    private void doExecute() {
        if (resolvedCommand == null) {
            context.commandNotFoundError(parser.commandName().orElseThrow());
        } else {
            doExecuteCommand(resolvedCommand);
        }
    }

    /**
     * Execute the given {@link CommandModel} instance.
     *
     * @param command command to execute
     */
    private void doExecuteCommand(CommandModel command) {
        try {
            if (commandError != null) {
                throw commandError;
            }
            context.applyProperties();
            command.createExecution(commandResolver).execute(context);
        } catch (CommandParserException ex) {
            context.error("%s%nSee '%s %s --help'", ex.getMessage(), context.cliName(), command.command().name());
        } catch (Throwable t) {
            context.error(t);
        }
    }

    /**
     * Resolve the {@code --help} option and return the {@code help} command if found.
     *
     * @param command fallback command
     * @return {@code help} command if the {@code --help} option is provided, otherwise the supplied fallback command
     */
    private CommandModel mapHelp(CommandModel command) {
        return parser.globalResolver().resolve(GlobalOptions.HELP_FLAG_INFO) ? new HelpCommand() : command;
    }

    /**
     * Execute a sub-command.
     *
     * @param context command context
     * @param args    raw command line arguments
     */
    static void execute2(CommandContext context, String... args) {
        new CommandRunner(context, args).execute();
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
     * CommandRunner builder.
     */
    public static final class Builder extends CommandContext.Builder<Builder> {

        private String[] args;

        /**
         * Set the raw command line arguments.
         *
         * @param args raw arguments
         * @return this builder
         */
        public Builder args(String... args) {
            this.args = args;
            return this;
        }

        /**
         * Build the command runner instance.
         *
         * @return CommandRunner
         */
        public CommandRunner build() {
            return new CommandRunner(buildContext(), args);
        }
    }
}
