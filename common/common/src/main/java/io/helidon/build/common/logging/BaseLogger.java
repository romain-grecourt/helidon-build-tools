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
package io.helidon.build.common.logging;

import java.util.Objects;

/**
 * Base logger implementation.
 */
public abstract class BaseLogger implements Logger {

    private final Formatter formatter;
    private final Writer handler;

    /**
     * Create a new instance.
     *
     * @param formatter formatter
     * @param writer    writer
     */
    protected BaseLogger(Formatter formatter, Writer writer) {
        this.formatter = Objects.requireNonNull(formatter, "formatter is null");
        this.handler = Objects.requireNonNull(writer, "writer is null");
    }

    @Override
    public void log(Level level, Throwable thrown, String message, Object... args) {
        Objects.requireNonNull(level, "level is null");
        if (message == null) {
            message = "<null>";
        } else if (args != null) {
            for (int i = 0; i < args.length; i++) {
                if (args[i] == null) {
                    args[i] = "<null>";
                }
            }
        }

        Level recorderLevel = LoggerSupport.recordLevel();
        boolean record = recorderLevel != null && level.ordinal() >= recorderLevel.ordinal();
        boolean write = level.ordinal() >= level().ordinal();
        if (record || write) {
            String entry = formatter.format(level, thrown, String.format(message, args == null ? new Object[0] : args));
            if (record) {
                LoggerSupport.record(level, entry);
            }
            if (write) {
                handler.write(level, thrown, entry);
            }
        }
    }
}
