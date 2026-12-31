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
package io.helidon.build.cli.impl;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import io.helidon.build.common.Ambient;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Tests {@link Plugins}.
 */
class PluginsTest {

    @Test
    void testPluginJarFollowsUserConfig(@TempDir Path tempDir) throws IOException {
        String jarName = "cli-plugins-" + BuildProperties.buildRevision() + ".jar";
        UserConfig first = UserConfig.create(Files.createDirectory(tempDir.resolve("first")));
        UserConfig second = UserConfig.create(Files.createDirectory(tempDir.resolve("second")));

        Path firstJar = Files.writeString(first.pluginsDir().resolve(jarName), "first").toAbsolutePath();
        assertThat(Ambient.callWith(Ambient.of(first), Plugins::pluginJar), is(firstJar));

        Path secondJar = Files.writeString(second.pluginsDir().resolve(jarName), "second").toAbsolutePath();
        assertThat(Ambient.callWith(Ambient.of(second), Plugins::pluginJar), is(secondJar));
    }
}
