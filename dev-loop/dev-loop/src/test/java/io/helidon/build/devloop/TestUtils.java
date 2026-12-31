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

package io.helidon.build.devloop;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import io.helidon.build.common.logging.Logger;
import io.helidon.build.devloop.maven.DefaultProjectSupplier;
import io.helidon.build.devloop.maven.EmbeddedMavenExecutor;
import io.helidon.build.devloop.maven.ForkedMavenExecutor;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.is;

/**
 * Class TestUtils.
 */
class TestUtils {

    private static final Logger LOGGER = Logger.global();

    private TestUtils() {
    }

    static BuildLoop newLoop(Path projectRoot,
                             boolean initialClean,
                             boolean watchBinariesOnly,
                             int stopCycleNumber) {
        return newLoop(projectRoot, initialClean, watchBinariesOnly, new TestMonitor(stopCycleNumber));
    }

    static BuildLoop newLoop(Path projectRoot,
                             boolean initialClean,
                             boolean watchBinariesOnly,
                             BuildMonitor monitor) {
        return BuildLoop.builder()
                        .buildExecutor(buildExecutor(projectRoot, monitor))
                        .clean(initialClean)
                        .watchBinariesOnly(watchBinariesOnly)
                        .projectSupplier(new DefaultProjectSupplier())
                        .build();
    }

    static BuildExecutor buildExecutor(Path projectRoot, BuildMonitor monitor) {
        if ("true".equals(System.getProperty("use.embedded.maven.executor"))) {
            LOGGER.info("Using embedded maven executor");
            return new EmbeddedMavenExecutor(projectRoot, monitor);
        } else {
            LOGGER.info("Using forked maven executor");
            return new ForkedMavenExecutor(projectRoot, monitor, 5 * 60);
        }
    }

    static <T extends BuildMonitor> T run(BuildLoop loop) throws InterruptedException {
        return run(loop, 120);
    }

    @SuppressWarnings("unchecked")
    static <T extends BuildMonitor> T run(BuildLoop loop, int maxWaitSeconds) throws InterruptedException {
        loop.start();
        LOGGER.info("Waiting up to %d seconds for build loop completion", maxWaitSeconds);
        var stopped = loop.waitForStopped(maxWaitSeconds, TimeUnit.SECONDS);
        if (!stopped) {
            loop.stop(0L);
        }
        assertThat("build loop stopped within the timeout", stopped, is(true));
        return (T) loop.monitor();
    }
}
