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

import java.io.IOException;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests template compilation and rendering.
 */
class HandlebarsTest {
    private final Handlebars handlebars = Handlebars.builder().build();

    @Test
    void testEscaping() {
        Template template = handlebars.compile("{{text}}|{{{text}}}|{{& text}}");
        String text = "<&>\"'\u0060=";
        assertThat(template.render(Map.of("text", text)), is("&lt;&amp;&gt;&quot;&#x27;&#x60;&#x3D;|" + text + "|" + text));
        Template raw = Handlebars.builder().escaping(Escaping.RAW).build().compile("{{text}}");
        assertThat(raw.render(Map.of("text", text)), is(text));
    }

    @Test
    void testSections() {
        Template template = handlebars.compile("{{#items}}{{.}}:{{name}};{{/items}}{{^items}}empty{{/items}}");
        assertThat(template.render(Map.of("items", List.of("a", "b"), "name", "parent")), is("a:parent;b:parent;"));
        assertThat(template.render(Map.of("items", List.of())), is("empty"));
    }

    @Test
    void testLegacySectionNewlines() {
        Handlebars mustache = Handlebars.builder().mustache().build();
        Map<String, ?> model = Map.of("items", List.of("a", "b"));
        assertThat(mustache.compile("{{#items}}{{.}}\n{{/items}}").render(model), is("ab"));
        assertThat(mustache.compile("{{#items}}\n{{.}}{{/items}}").render(model), is("ab"));
        assertThat(mustache.compile("{{#items}}\n{{.}}\n{{/items}}").render(model), is("a\nb\n"));
    }

    @Test
    void testMustacheNamesAndStandalonePartials() {
        Handlebars mustache = Handlebars.builder().mustache()
                .loader(name -> new StringReader("p\nq\n"))
                .build();
        Template template = mustache.compile("{{name}}\n{{~name}}\n  {{> fragment}}\nend");
        assertThat(template.render(Map.of("name", "first", "~name", "second")), is("first\nsecond\n  p\n  q\nend"));
    }

    @Test
    void testMustacheLiteralNameAndBooleanScope() {
        Handlebars mustache = Handlebars.builder().mustache().build();
        Template template = mustache.compile("{{team's-name}} {{#active}}{{.}}{{/active}}");
        assertThat(template.render(Map.of("team's-name", "Helidon", "active", true)), is("Helidon true"));
    }

    @Test
    void testEachAndRelativePaths() {
        Map<String, Object> items = new LinkedHashMap<>();
        items.put("foo", "one");
        items.put("bar", "two");
        Template template = handlebars.compile("{{#each items}}{{#if @first}}{{../prefix}}:{{/if}}"
                                                       + "{{@key}}={{this}}{{#unless @last}},{{/unless}}{{else}}empty{{/each}}");
        assertThat(template.render(Map.of("items", items, "prefix", "all")), is("all:foo=one,bar=two"));
        assertThat(template.render(Map.of("items", Map.of())), is("empty"));
    }

    @Test
    void testHelpers() {
        Handlebars engine = Handlebars.builder()
                .helper("label", arguments -> "<" + arguments.get(0) + arguments.get(1) + ">")
                .build();
        Template template = engine.compile("{{label name ' a'}}/{{{label missing ' b'}}}");
        assertThat(template.render(Map.of("name", "first")), is("&lt;first a&gt;/<null b>"));
    }

    @Test
    void testPartialContextAndWhitespace() throws IOException {
        Map<String, String> sources = Map.of(
                "main", "{{!-- a comment with }} inside --}}\nStart\n  {{> sub details}}\n\n{{~#if show~}}\n End{{~/if}} ",
                "sub", "{{title}}\nsecond\n");
        Handlebars engine = Handlebars.builder().loader(name -> new StringReader(sources.get(name))).build();
        Template template = engine.load("main");
        Map<String, ?> model = Map.of("details", Map.of("title", "first"), "show", true);
        assertThat(template.render(model), is("\nStart\n  first\nsecond\nEnd "));
    }

    @Test
    void testPartialNesting() throws IOException {
        Map<String, String> sources = Map.of(
                "tree", "{{name}}{{#each children}}{{> tree}}{{/each}}",
                "loop", "{{> loop}}");
        Handlebars engine = Handlebars.builder().loader(name -> new StringReader(sources.get(name))).build();
        Map<String, ?> leaf = Map.of("name", "b", "children", List.of());
        assertThat(engine.load("tree").render(Map.of("name", "a", "children", List.of(leaf))), is("ab"));
        Template loop = engine.load("loop");
        TemplateException exception = assertThrows(TemplateException.class, () -> loop.render(Map.of()));
        assertThat(exception.getMessage(), containsString("Partial nesting limit exceeded: loop"));
    }

    @Test
    void testPropertyResolverAndNullShadowing() {
        ValueResolver resolver = (model, property) -> {
            if (model instanceof String && property.equals("length")) {
                return Resolution.found(((String) model).length());
            }
            if (model instanceof String && property.equals("outer")) {
                return Resolution.found(null);
            }
            return Resolution.missing();
        };
        Template template = Handlebars.builder().valueResolver(resolver).build()
                .compile("{{item.length}}|{{#item}}{{outer}}/{{this}}/{{../outer}}{{/item}}");
        assertThat(template.render(Map.of("item", "hello", "outer", "outer")), is("5|/hello/outer"));
    }

    @Test
    void testWholePathResolverAndInitialScopes() throws IOException {
        ValueResolver resolver = new ValueResolver() {
            @Override
            public Resolution resolveProperty(Object model, String property) {
                return Resolution.missing();
            }

            @Override
            public Resolution resolvePath(Lookup lookup) {
                for (Object model : lookup.scopes()) {
                    Map<?, ?> map = (Map<?, ?>) model;
                    if (map.containsKey(lookup.path())) {
                        return Resolution.found(map.get(lookup.path()));
                    }
                }
                return lookup.resolveProperties();
            }
        };
        Template template = Handlebars.builder().valueResolver(resolver).build().compile("{{item.name}}/{{other}}");
        StringWriter destination = new StringWriter();
        template.renderScopes(List.of(Map.of("item.name", "override"), Map.of("item.name", "base", "other", 2)), destination);
        assertThat(destination.toString(), is("override/2"));
    }

    @Test
    void testReaderOwnership() throws IOException {
        StringReader reader = new StringReader("{{name}}");
        Template template = handlebars.compile(reader);
        assertThat(reader.read(), is(-1));
        assertThat(template.render(Map.of("name", "ok")), is("ok"));
    }

    @Test
    void testTemplateError() {
        TemplateException exception = assertThrows(TemplateException.class, () -> handlebars.compile("\n{{#open}}{{/other}}"));
        assertThat(exception.getMessage(), containsString(":2: Unexpected closing tag other"));
    }
}
