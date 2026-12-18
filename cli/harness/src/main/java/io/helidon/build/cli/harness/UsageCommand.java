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

import java.util.LinkedHashMap;
import java.util.Map;

import io.helidon.build.common.console.Console;

/**
 * Built-in usage command.
 */
final class UsageCommand extends CommandModel {

    static final String NAME = "";
    static final Map<String, String> GLOBAL_OPTIONS = createGlobalOptionsMap();

    private static final Console CONSOLE = Console.global();

    UsageCommand() {
        super(new CommandInfo(NAME, ""));
    }

    @Override
    boolean visible() {
        return false;
    }

    @Override
    public CommandExecution createExecution(CommandParser.Resolver resolver) {
        return this::execute;
    }

    private static Map<String, String> createGlobalOptionsMap() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put("-D<name>=<value>", "Define a system property");
        map.put(GlobalOptions.VERBOSE_FLAG_ARGUMENT, GlobalOptions.VERBOSE_FLAG_DESCRIPTION);
        map.put(GlobalOptions.DEBUG_FLAG_ARGUMENT, GlobalOptions.DEBUG_FLAG_DESCRIPTION);
        map.put(GlobalOptions.ERROR_FLAG_ARGUMENT, GlobalOptions.ERROR_FLAG_DESCRIPTION);
        map.put(GlobalOptions.PLAIN_FLAG_ARGUMENT, GlobalOptions.PLAIN_FLAG_DESCRIPTION);
        map.put(GlobalOptions.ARGS_FILE_OPTION_ARGUMENT, GlobalOptions.ARGS_FILE_OPTION_DESCRIPTION);
        map.put(GlobalOptions.PROPS_FILE_OPTION_ARGUMENT, GlobalOptions.PROPS_FILE_OPTION_DESCRIPTION);
        return map;
    }

    private void execute(CommandContext context) {
        Map<String, String> commands = new LinkedHashMap<>();
        for (CommandModel cmdModel : context.allCommands()) {
            CommandInfo cmdInfo = cmdModel.command();
            commands.put(cmdInfo.name(), cmdInfo.description());
        }
        int maxKeyWidth = OutputHelper.maxKeyWidth(GLOBAL_OPTIONS, commands);
        StringBuilder output = new StringBuilder();
        appendLine(output, "%n$(bold %s)%n", context.cliDescription());
        appendLine(output, "Usage: $(BLUE %s) [OPTIONS] $(italic COMMAND)%n", context.cliName());
        appendLine(output, "Options\n");
        appendLine(output, "%s", OutputHelper.table(GLOBAL_OPTIONS, maxKeyWidth));
        appendLine(output, "\nCommands\n");
        if (!commands.isEmpty()) {
            appendLine(output, "%s", OutputHelper.table(commands, maxKeyWidth));
        }
        appendLine(output, "%nRun $(BLUE %s) $(italic COMMAND) $(BLUE --help) for more information on a command.",
                context.cliName());
        CONSOLE.out().render(output.toString());
    }

    private static void appendLine(StringBuilder target, String format, Object... args) {
        target.append(String.format(format, args)).append(System.lineSeparator());
    }
}
