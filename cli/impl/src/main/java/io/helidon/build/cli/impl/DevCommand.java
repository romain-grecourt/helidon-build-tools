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

package io.helidon.build.cli.impl;

import java.io.OutputStream;
import java.util.function.Predicate;

import io.helidon.build.cli.harness.Command;
import io.helidon.build.cli.harness.CommandContext;
import io.helidon.build.cli.harness.CommandContext.Verbosity;
import io.helidon.build.cli.harness.Creator;
import io.helidon.build.cli.harness.Option.Flag;
import io.helidon.build.cli.harness.Option.KeyValue;
import io.helidon.build.common.OutputStreams;
import io.helidon.build.common.Strings;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleOutput;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.console.TerminalControl;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.maven.MavenCommand;

import static io.helidon.build.cli.common.CliProperties.HELIDON_CLI_PLUGIN_VERSION_PROPERTY;
import static io.helidon.build.cli.harness.CommandContext.Verbosity.NORMAL;
import static io.helidon.build.cli.impl.CommandRequirements.requireMinimumMavenVersion;
import static io.helidon.build.cli.impl.CommandRequirements.requireValidMavenProjectConfig;
import static java.lang.System.currentTimeMillis;

/**
 * The {@code dev} command.
 */
@Command(name = "dev", description = "Continuous application development")
public final class DevCommand extends BaseCommand {

    private final CommonOptions commonOptions;
    private final boolean clean;
    private final boolean fork;
    private final String appJvmArgs;
    private final String appArgs;
    private final String pluginVersion;
    private final boolean useCurrentPluginVersion;
    private TerminalModeOutput terminalModeOutput;

    /**
     * Constructor for {@link InitCommand}.
     *
     * @param commonOptions Common options.
     */
    DevCommand(CommonOptions commonOptions) {
        this(commonOptions, true, false, null, null, false, null,
             false, null, false);
    }

    @Creator
    DevCommand(CommonOptions commonOptions,
               @Flag(name = "clean", description = "Perform a clean before the first build") boolean clean,
               @Flag(name = "fork", description = "Fork mvn execution") boolean fork,
               @KeyValue(name = "app-jvm-args", description = "JVM args used when starting the application (space separated)")
                       String appJvmArgs,
               @KeyValue(name = "app-args", description = "Application args used when starting the application (space separated)")
                       String appArgs,
               @Flag(name = "app-debug", description = "Enable application debugger")
                       boolean appDebug,
               @KeyValue(name = "app-debug-port", description = "Specify application debugger port")
                       String appDebugPort,
               @Flag(name = "app-debug-no-wait", description = "Do not wait for debugger on application start")
                       boolean appDebugNoWait,
               @KeyValue(name = "plugin-version", description = "helidon-cli-maven-plugin version", visible = false)
                       String pluginVersion,
               @Flag(name = "current", description = "Use the build version as the helidon-cli-maven-plugin version",
                       visible = false)
                       boolean useCurrentPluginVersion) {
        super(commonOptions, true);
        this.commonOptions = commonOptions;
        this.clean = clean;
        this.fork = fork;
        this.appJvmArgs = appJvmArgs(appJvmArgs, appDebug, appDebugPort, appDebugNoWait);
        this.appArgs = appArgs;
        this.pluginVersion = pluginVersion;
        this.useCurrentPluginVersion = useCurrentPluginVersion;
    }

    private static String appJvmArgs(String appJvmArgs, boolean appDebug, String appDebugPort, boolean appDebugNoWait) {
        String result = Strings.isValid(appJvmArgs) ? appJvmArgs : null;
        String debugArgs = debugArgs(appDebug, appDebugPort, appDebugNoWait);
        return debugArgs == null ? result : result == null ? debugArgs : result + " " + debugArgs;
    }

    private static String debugArgs(boolean appDebug, String appDebugPort, boolean appDebugNoWait) {
        boolean havePort = Strings.isValid(appDebugPort);
        if (appDebug || havePort || appDebugNoWait) {
            String port = havePort ? appDebugPort : "5005";
            String suspend = appDebugNoWait ? "n" : "y";
            return String.format("-agentlib:jdwp=transport=dt_socket,server=y,suspend=%s,address=*:%s", suspend, port);
        } else {
            return null;
        }
    }

    @Override
    protected void assertPreconditions() {
        requireMinimumMavenVersion();
        requireValidMavenProjectConfig(commonOptions);
    }

    @Override
    protected void invoke(CommandContext context) throws Exception {

        // Dev goal

        String devGoal = "io.helidon.build-tools:helidon-cli-maven-plugin";
        String cliPluginVersionProperty = null;
        String defaultPluginVersion = defaultHelidonPluginVersion(pluginVersion, useCurrentPluginVersion);
        String cliPluginVersion = cliPluginVersion(defaultPluginVersion);
        if (cliPluginVersion != null) {
            Logger.global().verbose("Using CLI plugin version %s", cliPluginVersion);
            devGoal += ":" + cliPluginVersion;
            // Pass along the version so that the loop can specify it when doing full builds
            cliPluginVersionProperty = String.format("-D%s=%s", HELIDON_CLI_PLUGIN_VERSION_PROPERTY, cliPluginVersion);
        }
        devGoal += ":dev";

        // Application args

        String jvmArgs = appJvmArgs == null ? null : "-Ddev.appJvmArgs=" + appJvmArgs;
        String args = appArgs == null ? null : "-Ddev.appArgs=" + appArgs;

        // Clear terminal and print header if in terminal mode

        Verbosity verbosity = context.verbosity();
        boolean terminalMode = verbosity == NORMAL;
        Console console = context.console();
        if (terminalMode) {
            new TerminalControl(console).clearScreen();
            printState("starting", false);
            terminalModeOutput = new TerminalModeOutput(console);
        }

        // Execute helidon-maven-cli-plugin to enter dev loop

        ConsoleOutput stdOut = terminalMode
                ? Console.builder()
                        .from(console)
                        .output(OutputStreams.text(terminalModeOutput::writeText, terminalModeOutput::flush, () -> { }))
                        .build().out()
                : console.out();

        Predicate<String> filter = terminalMode
                ? terminalModeOutput
                : DevCommand::printAllLines;

        try (OutputStream output = OutputStreams.lines(stdOut.outputStream(), filter, line -> line);
             OutputStream error = OutputStreams.lines(console.err().outputStream(), filter, line -> line)) {
            MavenCommand.builder()
                    .inheritInput()
                    .beforeShutdown(this::exiting)
                    .console(Console.builder()
                            .from(console)
                            .recorder(ConsoleRecorder.empty())
                            .output(output)
                            .error(error)
                            .build())
                    .addArgument(devGoal)
                    .addArgument("-Ddev.clean=" + clean)
                    .addArgument("-Ddev.fork=" + fork)
                    .addArgument("-Ddev.terminalMode=" + terminalMode)
                    .addArguments(context.propertyArgs(true))
                    .addOptionalArgument(cliPluginVersionProperty)
                    .addOptionalArgument(jvmArgs)
                    .addOptionalArgument(args)
                    .directory(commonOptions.project())
                    .build()
                    .execute();
        }
    }

    private void exiting() {
        new TerminalControl(context().console()).showCursor();
        printState("exiting", true);
    }

    private void printState(String state, boolean newline) {
        String message = String.format("%n$(bold helidon dev) $(bold,bright,green %s)", state);
        if (newline) {
            message += System.lineSeparator();
        }
        console().out().render(message);
        console().out().flush();
    }

    private static boolean printAllLines(String line) {
        return true;
    }

    /**
     * A stateful filter/transform that cleans up output from {@code DevLoop}.
     */
    private static class TerminalModeOutput implements Predicate<String> {

        private static final String[] SPINNER = {
                ".   ",
                "..  ",
                "... ",
                " .. ",
                "  . "
        };

        private boolean debugger;
        private long lastProgressMillis;
        private int progressIndex;
        private boolean progressStarted;
        private boolean progressCompleted;
        private boolean skipHeader;
        private boolean devLoopStarted;
        private boolean building;
        private boolean buildFailed;
        private int buildFailedErrorCount;
        private boolean suspendOutput;
        private boolean insertLine;
        private boolean appendLine;
        private boolean insertLineIfError;
        private final Console console;

        private TerminalModeOutput(Console console) {
            this.console = console;
        }

        @Override
        public boolean test(String line) {
            if (devLoopStarted) {
                if (line.contains("helidon dev")) {
                    clearProgressIndicator();
                    if (skipHeader) {
                        skipHeader = false;
                        console.out().println();
                    } else {
                        header(line);
                    }
                    console.out().flush();
                    return false;
                } else if (line.startsWith("|")) {
                    if (line.contains("building")) {
                        insertLineIfError = true;
                        building = true;
                        buildFailed = false;
                    } else if (line.contains("completed")) {
                        building = false;
                        buildFailed = false;
                    } else if (line.contains("starting")) {
                        appendLine = true;
                        building = false;
                    } else if (line.contains("failed")) {
                        insertLine = true;
                        building = false;
                    }
                    restoreOutput();
                    return true;
                } else if (building && (line.startsWith("Download") || line.startsWith("Progress "))) {
                    return false;
                } else if (line.startsWith("SLF4J:")) {
                    return false;
                } else if (buildFailed) {
                    return isErrorMessage(line);
                } else if (suspendOutput) {
                    return false;
                } else if (line.contains("BUILD FAILURE")) {
                    buildFailed = true;
                    building = false;
                    return false;
                } else if (line.contains("BUILD SUCCESS") || line.contains("[Help")) {
                    suspendOutput();
                    building = false;
                    buildFailed = false;
                    return false;
                } else {
                    return !line.equals(" @ ");
                }
            } else if (line.endsWith("loop started")) {
                devLoopStarted = true;
                insertLine = !console.ansi();
                return false;
            } else if (line.startsWith("Listening for transport")) {
                debugger = true;
                return true;
            } else if (isErrorMessage(line)) {
                return true;
            } else {
                updateProgress(line);
                return false;
            }
        }

        private boolean isErrorMessage(String line) {
            if (errorMessage(line) != null) {
                devLoopStarted = true;
                if (buildFailed) {
                    buildFailedErrorCount++;
                    if (buildFailedErrorCount >= 2) {
                        // Only log the first error if build failed.
                        return false;
                    }
                }
                insertLine = true;
                insertLineIfError = console.ansi();
                return true;
            } else {
                return false;
            }
        }

        private void suspendOutput() {
            suspendOutput = true;
        }

        private void restoreOutput() {
            suspendOutput = false;
        }

        private void updateProgress(String line) {
            if (!progressCompleted) {
                if (debugger) {
                    console.out().println();
                    progressCompleted = true;
                } else if (!skipHeader) {
                    if (line.contains("Downloading from")) {
                        header("$(bold helidon dev)");
                        console.out().render("$(bold |) $(bold,blue  downloading artifacts ");
                        console.out().flush();
                        skipHeader = true;
                        progressStarted = false;
                    }
                }
                if (console.ansi()) {
                    updateProgressIndicator();
                }
            }
        }

        private void updateProgressIndicator() {
            final long currentMillis = currentTimeMillis();
            if (progressStarted) {
                final long elapsedMillis = currentMillis - lastProgressMillis;
                if (elapsedMillis >= 100L) {
                    new TerminalControl(console).rewriteLine(SPINNER[progressIndex++]);
                }
            } else {
                new TerminalControl(console).hideCursor();
                console.out().render(SPINNER[progressIndex++]);
                console.out().flush();
                progressStarted = true;
            }
            if (progressIndex == SPINNER.length) {
                progressIndex = 0;
            }
            lastProgressMillis = currentMillis;
        }

        private void clearProgressIndicator() {
            if (progressStarted) {
                final int charsToClear = SPINNER[0].length();
                final String blank = " ".repeat(charsToClear);
                new TerminalControl(console).rewriteLine(charsToClear, blank);
                new TerminalControl(console).showCursor();
                progressCompleted = true;
            }
        }

        private void header(String line) {
            StringBuilder output = new StringBuilder();
            if (new TerminalControl(console).clearScreen()) {
                output.append(System.lineSeparator())
                        .append(line)
                        .append(System.lineSeparator());
            }
            output.append(System.lineSeparator());
            console.out().render(output.toString());
        }

        private static String errorMessage(String line) {
            if (line.startsWith("[")) {
                int levelEnd = line.indexOf("]");
                if (levelEnd > 0) {
                    String level = line.substring(0, levelEnd);
                    if (level.contains("ERROR")
                        || level.contains("FATAL")) {
                        return line.substring(levelEnd + 2);
                    }
                }
            }
            return null;
        }

        private void writeText(String line) {
            if (line == null) {
                return;
            }
            if (!line.isBlank()) {
                if (insertLine) {
                    console.out().println();
                    insertLine = false;
                }
                if (line.startsWith("[")) {
                    String errorMessage = errorMessage(line);
                    if (Strings.isValid(errorMessage)) {
                        if (insertLineIfError) {
                            console.out().println();
                            insertLineIfError = false;
                        }
                        console.out().println(errorMessage);
                    }
                } else {
                    console.out().print(line);
                }
                if (appendLine) {
                    console.out().println();
                    appendLine = false;
                }
            }
        }

        private void flush() {
            console.out().flush();
        }
    }
}
