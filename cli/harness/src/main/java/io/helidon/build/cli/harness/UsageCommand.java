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

import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.ansi.AnsiTable;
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
        return UsageCommand::printUsage;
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

    static void printUsage(CommandContext context) {
        Map<String, String> commands = new LinkedHashMap<>();
        for (CommandModel cmdModel : context.allCommands()) {
            CommandInfo cmdInfo = cmdModel.command();
            commands.put(cmdInfo.name(), cmdInfo.description());
        }
        var out = CONSOLE.out();
        var buf = new StringBuilder();
        var block = Console.Output.create(OutputStreams.text(buf), out.renderer());
        block.renderLine(
                "%n$(bold %s)%n%nUsage: $(BLUE %s) [OPTIONS] $(italic COMMAND)%n",
                context.cliDescription(), context.cliName());

        var table = new AnsiTable<Map.Entry<String, String>>()
                .indent(2)
                .separator("    ")
                .column(Map.Entry::getKey)
                .column(Map.Entry::getValue)
                .sizeFrom(GLOBAL_OPTIONS.entrySet(), commands.entrySet());
        block.renderLine("Options%n%n%s%n%nCommands%n", table.format(GLOBAL_OPTIONS.entrySet()));
        if (!commands.isEmpty()) {
            block.renderLine(table.format(commands.entrySet()));
        }
        block.renderLine(
                "%nRun $(BLUE %s) $(italic COMMAND) $(BLUE --help) for more information on a command.",
                context.cliName());
        out.print(buf.toString());
    }
}
