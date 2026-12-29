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

package io.helidon.build.common.handlebars;

/**
 * Escaping policy for interpolated text.
 */
@FunctionalInterface
public interface Escaping {
    /**
     * HTML escaping used by default.
     */
    Escaping HTML = Escaping::html;

    /**
     * Verbatim interpolation.
     */
    Escaping RAW = value -> value;

    /**
     * Escape formatted text.
     *
     * @param value non-null value to escape
     * @return escaped text
     */
    String escape(String value);

    private static String html(String value) {
        StringBuilder escaped = null;
        int start = 0;
        for (int i = 0; i < value.length(); i++) {
            String entity = entity(value.charAt(i));
            if (entity != null) {
                if (escaped == null) {
                    escaped = new StringBuilder();
                }
                escaped.append(value, start, i).append(entity);
                start = i + 1;
            }
        }
        return escaped == null ? value : escaped.append(value, start, value.length()).toString();
    }

    private static String entity(char c) {
        switch (c) {
            case '&':
                return "&amp;";
            case '<':
                return "&lt;";
            case '>':
                return "&gt;";
            case '"':
                return "&quot;";
            case '\'':
                return "&#x27;";
            case '`':
                return "&#x60;";
            case '=':
                return "&#x3D;";
            default:
                return null;
        }
    }
}
