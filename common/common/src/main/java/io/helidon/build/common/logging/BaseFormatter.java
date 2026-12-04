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

import java.io.PrintWriter;
import java.io.StringWriter;

import io.helidon.build.common.logging.Logger.Level;

/**
 * Base log formatter.
 */
abstract class BaseFormatter implements Logger.Formatter {

    static final String EOL = System.lineSeparator();

    static String trace(Level level, Throwable thrown) {
        if (thrown != null) {
            if (level == Level.DEBUG) {
                StringWriter sw = new StringWriter();
                try (PrintWriter pw = new PrintWriter(sw)) {
                    thrown.printStackTrace(pw);
                    return sw.toString();
                } catch (Exception ignored) {
                }
            } else if (level == Level.VERBOSE) {
                return thrown.toString();
            }
        }
        return null;
    }
}
