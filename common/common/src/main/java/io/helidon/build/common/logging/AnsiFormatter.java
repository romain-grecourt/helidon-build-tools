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

import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.logging.Logger.Level;

import static io.helidon.build.common.ansi.AnsiStyle.BoldYellow;
import static io.helidon.build.common.ansi.AnsiStyle.Italic;
import static io.helidon.build.common.ansi.AnsiStyle.ItalicRed;
import static io.helidon.build.common.ansi.AnsiStyle.Red;

/**
 * Ansi log handler.
 */
final class AnsiFormatter extends BaseFormatter {

    private static final AnsiFormatter INSTANCE = new AnsiFormatter();

    static AnsiFormatter get() {
        return INSTANCE;
    }

    @Override
    public String format(Level level, Throwable thrown, String message, Object... args) {
        if (args != null && args.length > 0) {
            message = String.format(message, args);
        }
        String rendered = Ansi.get().render(message);
        String trace = trace(level, thrown);
        String entry;
        if (trace != null) {
            entry = Italic.apply(rendered.isEmpty() ? trace : rendered + EOL + trace);
        } else if (level == Level.DEBUG) {
            entry = Italic.apply(rendered);
        } else if (level == Level.ERROR) {
            entry = ItalicRed.apply(rendered);
        } else {
            entry = rendered;
        }
        switch (level) {
            case WARN:
                return BoldYellow.apply("warning: ") + entry;
            case ERROR:
                return Red.apply("error: ") + entry;
            default:
                return entry;
        }
    }
}
