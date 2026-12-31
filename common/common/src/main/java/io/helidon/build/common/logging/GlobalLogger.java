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
package io.helidon.build.common.logging;

import io.helidon.build.common.Ambient;
import io.helidon.build.common.LazyValue;

final class GlobalLogger implements Logger {
    static final Logger INSTANCE = new GlobalLogger();
    private static final LazyValue<Logger> FALLBACK = new LazyValue<>(() -> Logger.create(Level.initial()));

    private GlobalLogger() {
    }

    static Logger current() {
        Logger logger = Ambient.current().get(Logger.class).orElseGet(FALLBACK);
        if (logger == INSTANCE) {
            throw new IllegalStateException("Bind Logger.current() to select the current logger");
        }
        return logger;
    }

    @Override
    public Level level() {
        return current().level();
    }

    @Override
    public Logger level(Level level) {
        current().level(level);
        return this;
    }

    @Override
    public boolean isEnabled(Level level) {
        return current().isEnabled(level);
    }

    @Override
    public void log(Level level, Throwable thrown, String message, Object... args) {
        current().log(level, thrown, message, args);
    }
}
