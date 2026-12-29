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
 * The result of a model lookup. A property that exists can have a null value.
 */
public final class Resolution {
    private static final Resolution MISSING = new Resolution(false, null);
    private static final Resolution NULL = new Resolution(true, null);

    private final boolean found;
    private final Object value;

    private Resolution(boolean found, Object value) {
        this.found = found;
        this.value = value;
    }

    /**
     * Create a successful lookup result.
     *
     * @param value property value, possibly null
     * @return a successful result
     */
    public static Resolution found(Object value) {
        return value == null ? NULL : new Resolution(true, value);
    }

    /**
     * Return the result for a missing property.
     *
     * @return a missing result
     */
    public static Resolution missing() {
        return MISSING;
    }

    /**
     * Test whether the lookup found a property.
     *
     * @return whether the property exists
     */
    public boolean found() {
        return found;
    }

    /**
     * Return the value.
     *
     * @return property value, or null for a missing property
     */
    public Object value() {
        return value;
    }
}
