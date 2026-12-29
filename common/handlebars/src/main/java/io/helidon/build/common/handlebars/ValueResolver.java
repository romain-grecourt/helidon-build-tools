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

import java.util.List;

/**
 * Resolves properties on application model objects.
 */
@FunctionalInterface
public interface ValueResolver {
    /**
     * Resolve a single property. A missing result allows the engine to try its built-in map lookup.
     *
     * @param model model object
     * @param property property name
     * @return lookup result
     */
    Resolution resolveProperty(Object model, String property);

    /**
     * Resolve an entire path. The default traverses the model using property lookup.
     *
     * @param lookup path and model scopes for this lookup
     * @return lookup result
     */
    default Resolution resolvePath(Lookup lookup) {
        return lookup.resolveProperties();
    }

    /**
     * Format a non-null interpolation value before applying the escaping policy.
     *
     * @param value value to format
     * @return formatted value
     */
    default String stringify(Object value) {
        return value.toString();
    }

    /**
     * Information available when resolving a path.
     */
    interface Lookup {
        /**
         * Return the complete name, excluding any explicit scope qualifier such as {@code ../}.
         *
         * @return path
         */
        String path();

        /**
         * Return the model scopes in innermost-first order.
         *
         * @return read-only scopes
         */
        List<?> scopes();

        /**
         * Traverse the path with property lookup.
         *
         * @return lookup result
         */
        Resolution resolveProperties();
    }
}
