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
package io.helidon.build.cli.harness;

import java.util.function.BiFunction;

/**
 * Internal options.
 */
public final class InternalOptions {

    private final BiFunction<String, String, String> lookup;

    /**
     * Create a new instance.
     *
     * @param lookup function used to look up the internal options
     */
    public InternalOptions(BiFunction<String, String, String> lookup) {
        this.lookup = lookup != null ? lookup : (v1, v2) -> v2;
    }

    /**
     * Rich text option.
     */
    public static final String RICH_TEXT_KEY = "use.rich.text";

    /**
     * Rich text option default value.
     */
    public static final String RICH_TEXT_DEFAULT_VALUE = "true";

    /**
     * Returns whether rich text should be disabled.
     *
     * @return {@code true} if rich text should not be used (equivalent to {@code --plain} option).
     */
    public boolean richTextDisabled() {
        return !Boolean.parseBoolean(lookup.apply(RICH_TEXT_KEY, RICH_TEXT_DEFAULT_VALUE));
    }
}
