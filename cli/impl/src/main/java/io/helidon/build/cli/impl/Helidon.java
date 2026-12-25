/*
 * Copyright (c) 2021, 2026 Oracle and/or its affiliates.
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

import java.io.PrintStream;

import io.helidon.build.cli.common.ImageInfo;
import io.helidon.build.cli.harness.CommandFailedException;
import io.helidon.build.cli.harness.CommandLineInterface;
import io.helidon.build.cli.harness.CommandRunner;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.ansi.AnsiException;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;

import sun.misc.Signal;

/**
 * Helidon CLI definition and entry-point.
 */
@CommandLineInterface(
        name = "helidon",
        description = "Helidon command line tool",
        commands = {
                BuildCommand.class,
                DevCommand.class,
                InfoCommand.class,
                InitCommand.class,
                VersionCommand.class
        })
public final class Helidon {

    private static final Console CONSOLE = Console.global();
    private static final Logger LOGGER = Logger.global();

    private Helidon() {
    }

    /**
     * Run the CLI as a standalone process.
     *
     * @param args raw command line arguments
     */
    public static void main(String... args) {
        if (ImageInfo.inImageRuntimeCode()) {
            // trigger shutdown hooks on Ctrl-C in the native CLI
            Signal.handle(new Signal("INT"), signal -> System.exit(0));
        }

        Console.Output out = CONSOLE.out();
        Console.Output err = CONSOLE.err();
        try {
            execute(args);
        } catch (CommandFailedException e) {
            boolean verbose = LOGGER.isEnabled(Level.VERBOSE);
            if (verbose) {
                out.println();
            }
            Throwable cause = e.getCause();
            if (cause instanceof AnsiException) {
                out.println(cause.getMessage());
            } else if (e.showStackTrace()) {
                try (PrintStream errStream = err.printStream()) {
                    cause.printStackTrace(errStream);
                }
            } else {
                err.renderLine("$(red error:) $(none %s)", Ansi.escape(e.getMessage()));
            }
            if (verbose) {
                out.println();
            }
            System.exit(1);
        } catch (RuntimeException e) {
            String message = e.getMessage();
            err.println(message == null ? e.toString() : message);
            System.exit(1);
        }
    }

    /**
     * Execute a command using the active console, logger, and ANSI state.
     *
     * @param args raw command line arguments
     * @throws CommandFailedException if the command fails
     */
    public static void execute(String... args) {
        UserConfig config = UserConfig.current();
        try (var ignored = config.applySystemProperties()) {
            CommandRunner.builder()
                    .args(args)
                    .optionLookup(config::property)
                    .cliClass(Helidon.class)
                    .build()
                    .execute();
        }
    }
}
