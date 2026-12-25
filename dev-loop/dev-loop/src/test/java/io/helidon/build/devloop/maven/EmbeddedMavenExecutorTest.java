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

package io.helidon.build.devloop.maven;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.ProcessMonitor;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.devloop.TestMonitor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;

// the invoker also discovers this test and uses a plugin classloader
@EnabledIfSystemProperty(named = "surefire.test.class.path", matches = ".+")
class EmbeddedMavenExecutorTest {

    @Test
    void testParallelBuildOutput(@TempDir Path project) throws Exception {
        Files.writeString(project.resolve("pom.xml"), String.join("\n",
                "<project>",
                "  <modelVersion>4.0.0</modelVersion>",
                "  <groupId>test</groupId>",
                "  <artifactId>embedded-output-test</artifactId>",
                "  <version>1</version>",
                "  <packaging>pom</packaging>",
                "</project>",
                ""));

        Path mavenHome = Path.of(System.getProperty("maven.home"));
        String classPath = String.join(File.pathSeparator,
                                       mavenHome.resolve("boot").resolve("*").toString(),
                                       mavenHome.resolve("lib").resolve("*").toString(),
                                       System.getProperty("surefire.test.class.path"));
        ProcessBuilder process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                                                    "-Dmaven.home=" + mavenHome,
                                                    "-Dmaven.multiModuleProjectDirectory=" + project,
                                                    "-Duser.home=" + project,
                                                    "-Dorg.slf4j.simpleLogger.cacheOutputStream=true",
                                                    "-cp", classPath,
                                                    Child.class.getName(), project.toString());
        ProcessMonitor.builder().processBuilder(process).build().execute(30, TimeUnit.SECONDS);
    }

    public static final class Child {
        private Child() {
        }

        public static void main(String[] args) throws Exception {
            Path project = Path.of(args[0]);
            var executor = new EmbeddedMavenExecutor(project, new TestMonitor(0));
            var first = ConsoleRecorder.create(Console.quiet());
            var second = ConsoleRecorder.create(Console.quiet());

            Console.runWith(first, () -> executor.execute("-B", "-o", "-T2", "validate"));
            String firstOutput = first.output();
            assertThat(firstOutput, containsString("Building embedded-output-test 1"));

            Console.runWith(second, () -> executor.execute("-B", "-o", "-T2", "validate"));
            assertThat(second.output(), containsString("Building embedded-output-test 1"));
            assertThat(first.output(), is(firstOutput));
        }
    }
}
