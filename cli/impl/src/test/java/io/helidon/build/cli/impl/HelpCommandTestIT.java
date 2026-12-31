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

import java.nio.file.Path;

import io.helidon.build.common.ProcessInvocation.ProcessFailedException;
import io.helidon.build.common.test.utils.WorkDirExtension;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.helidon.build.cli.impl.CliFixture.cli;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests standalone help and argument diagnostics.
 */
@ExtendWith(WorkDirExtension.class)
class HelpCommandTestIT {

    private final Path workDir;

    HelpCommandTestIT(Path workDir) {
        this.workDir = workDir;
    }

    @Test
    void testCliHelp() throws Exception {
        String output = exec("help");
        assertThat(output, containsString("Helidon command line tool"));
    }

    @Test
    void testBuildCommandHelp() throws Exception {
        testHelp("build");
    }

    @Test
    void testDevCommandHelp() throws Exception {
        testHelp("dev");
    }

    @Test
    void testInfoCommandHelp() throws Exception {
        testHelp("info");
    }

    @Test
    void testInitCommandHelp() throws Exception {
        testHelp("init");
    }

    @Test
    void testVersionCommandHelp() throws Exception {
        testHelp("version");
    }

    @Test
    void testUnknownCommandUsesEffectiveLogLevelForSpacing() throws Exception {
        try (var monitor = cli(workDir)
                .args("-Dlog.level=VERBOSE", "unknown", "init", "--help", "--plain")
                .start()) {
            var failure = assertThrows(ProcessFailedException.class, monitor::await);
            assertThat(failure.exitCode(), is(1));
            assertThat(monitor.stdErr(), containsString("error: 'unknown' is not a valid command."));
            assertThat(monitor.stdOut(), is(System.lineSeparator().repeat(2)));
        }
    }

    @Test
    void testMalformedCommandUsesGlobalOptions() throws Exception {
        try (var monitor = cli(workDir)
                .args("bad/name", "--plain", "--verbose")
                .start()) {
            var failure = assertThrows(ProcessFailedException.class, monitor::await);
            assertThat(failure.exitCode(), is(1));
            assertThat(monitor.stdErr(), is("error: Invalid command name: bad/name" + System.lineSeparator()));
            assertThat(monitor.stdOut(), is(System.lineSeparator().repeat(2)));
        }
    }

    @Test
    void testParserFailureKeepsHelpHintWithErrorFlag() throws Exception {
        try (var monitor = cli(workDir)
                .args("info", "--no-such-option", "--plain", "--error")
                .start()) {
            var failure = assertThrows(ProcessFailedException.class, monitor::await);
            assertThat(failure.exitCode(), is(1));
            String stderr = monitor.stdErr();
            assertThat(stderr, containsString("no-such-option"));
            assertThat(stderr, containsString("See 'helidon info --help'"));
            assertThat(stderr, not(containsString("\tat ")));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void testUnreadableArgsFileReportsPlainDiagnostic(boolean plainFirst) throws Exception {
        String path = workDir.resolve("$(red logs) 100%.args").toString();
        String[] args = plainFirst
                ? new String[] {"--plain", "--args-file", path}
                : new String[] {"--args-file", path, "--plain"};
        try (var monitor = cli(workDir)
                .jvmArgs("-Dio.helidon.build.ansi=true")
                .args(args)
                .start()) {
            var failure = assertThrows(ProcessFailedException.class, monitor::await);
            assertThat(failure.exitCode(), is(1));
            String stderr = monitor.stdErr();
            assertThat(stderr, containsString(path));
            assertThat(stderr, not(containsString("\tat ")));
            assertThat(stderr, not(containsString("\033[")));
        }
    }

    private void testHelp(String command) throws Exception {
        String cmdHelp = exec(command, "--help");
        String helpCmd = exec("help", command);
        assertThat(helpCmd, is(cmdHelp));
        assertThat(helpCmd, containsString("Usage: helidon " + command));
    }

    private String exec(String... args) throws Exception {
        try (var monitor = cli(workDir)
                .args(args)
                .start()) {

            monitor.await();
            return monitor.plainOutput();
        }
    }
}
