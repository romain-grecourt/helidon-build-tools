/*
 * Copyright (c) 2018, 2026 Oracle and/or its affiliates.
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

package io.helidon.build.maven;

import java.util.List;

import io.helidon.build.common.logging.Logger;

import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugins.annotations.Component;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;

/**
 * Maven plugin that logs configured messages.
 */
@Mojo(name = "log", defaultPhase = LifecyclePhase.NONE)
public class LogMojo extends AbstractMojo {

    @Component
    private Logger logger;

    /**
     * Skip execution for this plugin.
     */
    @Parameter(defaultValue = "false", property = "log.skip")
    private boolean skip;

    /**
     * The messages.
     */
    @Parameter
    private List<String> messages;

    @Override
    public void execute() {
        try (Logger.Binding logging = Logger.bind(logger)) {
            if (skip) {
                Logger.global().info("execution skipped");
            } else {
                messages.forEach(msg -> Logger.global().info(msg == null ? "" : msg));
            }
            }
    }
}
