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
package io.helidon.build.common.ansi;

/**
 * Plain-text rich-text renderer.
 */
public final class PlainText extends RichText {

    private static final PlainText INSTANCE = new PlainText();

    private PlainText() {
    }

    @Override
    protected String render(String text, int tokenStart) {
        return new RichTextRenderer(text, tokenStart).render();
    }

    /**
     * Get the instance.
     *
     * @return PlainText
     */
    public static PlainText get() {
        return INSTANCE;
    }
}
