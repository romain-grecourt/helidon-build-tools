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
import java.time.Duration;
import java.util.ArrayList;

import io.helidon.build.common.JavaInvocation;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.devloop.TestMonitor;

import org.apache.maven.eventspy.AbstractEventSpy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.is;

// the invoker also discovers this test and uses a plugin classloader
@EnabledIfSystemProperty(named = "surefire.test.class.path", matches = ".+")
class EmbeddedMavenExecutorTest {

    @Test
    void testParallelBuildOutputAcrossInvocations(@TempDir Path project) throws Exception {
        Files.writeString(project.resolve("pom.xml"), String.join("\n",
                "<project>",
                "  <modelVersion>4.0.0</modelVersion>",
                "  <groupId>test</groupId>",
                "  <artifactId>embedded-output-test</artifactId>",
                "  <version>1</version>",
                "  <packaging>pom</packaging>",
                "</project>",
                ""));
        Path plexus = Files.createDirectories(project.resolve("extension/META-INF/plexus"));
        Files.writeString(plexus.resolve("components.xml"), String.join("\n",
                "<component-set>",
                "  <components>",
                "    <component>",
                "      <role>org.apache.maven.eventspy.EventSpy</role>",
                "      <role-hint>partial-output</role-hint>",
                "      <implementation>" + PartialOutputSpy.class.getName() + "</implementation>",
                "    </component>",
                "  </components>",
                "</component-set>",
                ""));

        Path mavenHome = Path.of(System.getProperty("maven.home"));
        String classPath = String.join(File.pathSeparator,
                                       mavenHome.resolve("boot") + File.separator + "*",
                                       mavenHome.resolve("lib") + File.separator + "*",
                                       System.getProperty("surefire.test.class.path"));
        try (var monitor = JavaInvocation.create()
                .executable(Path.of(System.getProperty("java.home"), "bin", "java"))
                .jvmArgs("-Dmaven.home=" + mavenHome,
                         "-Dmaven.multiModuleProjectDirectory=" + project,
                         "-Duser.home=" + project,
                         "-Dorg.slf4j.simpleLogger.cacheOutputStream=true",
                         "-cp", classPath)
                .mainClass(Child.class.getName())
                .args(project.toString())
                .start()) {
            monitor.await(Duration.ofSeconds(30));
        }
    }

    public static final class Child {
        private Child() {
        }

        public static void main(String[] args) throws Exception {
            Path project = Path.of(args[0]);
            var executor = new EmbeddedMavenExecutor(project, new TestMonitor(0));
            var stdout = new ArrayList<String>();
            var stderr = new ArrayList<String>();
            var console = Console.create(Console.quiet(),
                                         Console.Output.lines(stdout::add, Ansi.plain()),
                                         Console.Output.lines(stderr::add, Ansi.plain()));
            var first = ConsoleRecorder.create(console);
            var second = ConsoleRecorder.create(console);
            String extension = "-Dmaven.ext.class.path=" + project.resolve("extension");
            String[] mavenArgs = {"-B", "-o", "-T2", "-Dstyle.color=never", extension, "validate"};

            Console.runWith(first, () -> executor.execute(mavenArgs));
            String firstOutput = first.output();
            assertThat(firstOutput, containsString("Building embedded-output-test 1"));
            assertThat(stdout, hasItem("stdout tail"));
            assertThat(stderr, hasItem("stderr tail"));

            stdout.clear();
            stderr.clear();
            Console.runWith(second, () -> executor.execute(mavenArgs));
            assertThat(second.output(), containsString("Building embedded-output-test 1"));
            assertThat(first.output(), is(firstOutput));
            assertThat(stdout, hasItem("stdout tail"));
            assertThat(stderr, hasItem("stderr tail"));
        }
    }

    public static final class PartialOutputSpy extends AbstractEventSpy {
        @Override
        public void close() {
            System.out.print("stdout tail");
            System.err.print("stderr tail");
        }
    }
}
