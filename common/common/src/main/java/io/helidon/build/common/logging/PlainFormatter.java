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

import io.helidon.build.common.ansi.PlainText;
import io.helidon.build.common.logging.Logger.Level;

/**
 * Plain-text log formatter.
 */
class PlainFormatter extends BaseFormatter {

    private static final PlainFormatter INSTANCE = new PlainFormatter();
    private static final PlainText PLAIN_TEXT = PlainText.get();

    static PlainFormatter get() {
        return INSTANCE;
    }

    @Override
    public String format(Level level, Throwable thrown, String message, Object... args) {
        if (args != null && args.length > 0) {
            message = String.format(message, args);
        }
        String rendered = PLAIN_TEXT.render(message);
        String trace = trace(level, thrown);
        String entry = trace == null ? rendered : rendered.isEmpty() ? trace : rendered + EOL + trace;
        switch (level) {
            case WARN:
                return "WARNING: " + entry;
            case ERROR:
                return "ERROR: " + entry;
            default:
                return entry;
        }
    }
}
