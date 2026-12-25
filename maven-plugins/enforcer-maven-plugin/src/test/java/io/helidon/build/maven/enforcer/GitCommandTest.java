/*
 * Copyright (c) 2025, 2026 Oracle and/or its affiliates.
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
package io.helidon.build.maven.enforcer;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import io.helidon.build.common.ansi.AnsiState;
import io.helidon.build.common.logging.LoggerRecorder;
import io.helidon.build.common.test.utils.AmbientExtension;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;

import static io.helidon.build.common.FileUtils.resourceAsPath;
import static io.helidon.build.common.test.utils.LogMatchers.matches;
import static io.helidon.build.maven.enforcer.GitCommands.gitLog;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

@ExtendWith(AmbientExtension.class)
class GitCommandTest {

    private final LoggerRecorder recorder;

    GitCommandTest(LoggerRecorder recorder) {
        this.recorder = recorder;
    }

    @BeforeAll
    static void plainOutput() {
        AnsiState.disable();
    }

    @Test
    void testGitLog() throws IOException {
        var is = Files.newInputStream(resourceAsPath("/git.txt", GitCommandTest.class));
        var files = gitLog(Path.of("/root"), is);
        assertThat(files, is(Map.of(
                "foo/bar", 2000,
                "bar/foo", 2000,
                "foo/foo4", 2000,
                "foo/foo3", 2000,
                "foo/foo2", 2000,
                "foo/foo1", 2000
        )));

        assertThat(recorder.output(), matches("""
                WARNING: Unknown git operation for file: ${path:/root/foo/foo5}, ignored.
                """));
    }

    @Test
    void testWrongGitOperation() {
        String content = "0000-00-00" + System.lineSeparator() + "H";
        EnforcerException exception = assertThrows(EnforcerException.class,
                () -> gitLog(Path.of("/root"), new ByteArrayInputStream(content.getBytes())));
        assertThat(exception.getMessage(), is("Could not parse line H"));
    }

    @Test
    void testWrongDate() {
        String content = "000-00-00";
        EnforcerException exception = assertThrows(EnforcerException.class,
                () -> gitLog(Path.of("/root"), new ByteArrayInputStream(content.getBytes())));
        assertThat(exception.getMessage(), is("Failed to parse output, expecting date to be present"));
    }
}
