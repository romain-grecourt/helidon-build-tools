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

package io.helidon.build.archetype.engine.v2;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import io.helidon.build.archetype.engine.v2.Context.ValueKind;
import io.helidon.build.archetype.engine.v2.Context.Visibility;
import io.helidon.build.archetype.engine.v2.InputResolver.BatchResolver;
import io.helidon.build.archetype.engine.v2.InputResolver.InputValidationException;
import io.helidon.build.archetype.engine.v2.InputResolver.InteractiveResolver;
import io.helidon.build.archetype.engine.v2.InputResolver.InvalidInputException;
import io.helidon.build.archetype.engine.v2.Node.Visitor;
import io.helidon.build.archetype.engine.v2.ScriptInvoker.InvocationException;
import io.helidon.build.common.ansi.Ansi;
import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleRecorder;
import io.helidon.build.common.logging.Logger;
import io.helidon.build.common.logging.Logger.Level;
import io.helidon.build.common.logging.LoggerRecorder;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static io.helidon.build.archetype.engine.v2.Nodes.inputBoolean;
import static io.helidon.build.archetype.engine.v2.Nodes.inputEnum;
import static io.helidon.build.archetype.engine.v2.Nodes.inputList;
import static io.helidon.build.archetype.engine.v2.Nodes.inputOption;
import static io.helidon.build.archetype.engine.v2.Nodes.inputText;
import static io.helidon.build.archetype.engine.v2.Nodes.model;
import static io.helidon.build.archetype.engine.v2.Nodes.modelList;
import static io.helidon.build.archetype.engine.v2.Nodes.modelValue;
import static io.helidon.build.archetype.engine.v2.Nodes.output;
import static io.helidon.build.archetype.engine.v2.Nodes.regex;
import static io.helidon.build.archetype.engine.v2.Nodes.step;
import static io.helidon.build.archetype.engine.v2.Nodes.validation;
import static io.helidon.build.archetype.engine.v2.Nodes.variableText;
import static io.helidon.build.archetype.engine.v2.Nodes.variables;
import static io.helidon.build.common.FileUtils.location;
import static io.helidon.build.common.FileUtils.resourceAsPath;
import static io.helidon.build.common.Strings.normalizeNewLines;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests {@link InputResolver}.
 */
class InputResolverTest {

    @Test
    void testStylesInteractivePrompts() {
        var step = step("step", inputText("text-input").attribute("default", "value1"));
        assertThat(promptOutput(step, false), not(containsString("\033[")));
        assertThat(promptOutput(step, true), containsString("\033["));
    }

    @Test
    void testLogsValidationAtDebugLevel() {
        var recorder = LoggerRecorder.create(Logger.create(Level.ERROR), Logger.Formatter.plain(), Level.DEBUG);
        var node = step("step", inputBoolean("choice"));
        Logger.runWith(recorder, () -> prompt(node, "invalid\nyes\n"));
        assertThat(recorder.output(), containsString("invalid is not boolean"));
    }

    @Test
    void testUsesBoundConsole() {
        var context = new Context();
        var resolver = new InteractiveResolver(context);
        var node = step("step", inputText("first"), inputText("second"));
        var recorder = ConsoleRecorder.create(Console.builder()
                .input(Console.Input.create(new ByteArrayInputStream("café 東京\nnaïve 🌍\n".getBytes(UTF_8))))
                .build());
        Console.runWith(recorder, () -> ScriptInvoker.invoke(node, context, resolver));
        assertThat(context.scope().get("first").value().getString(), is("café 東京"));
        assertThat(context.scope().get("second").value().getString(), is("naïve 🌍"));
        assertThat(recorder.stdOut(), containsString("first"));
        assertThat(recorder.stdOut(), containsString("second"));
    }

    @Test
    void testEnumOption() {
        var step = step("step",
                inputEnum("enum-input", b -> b.attribute("default", "value3"),
                        inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                        inputOption("option2", "value2", output(model(modelList("colors", modelValue("green"))))),
                        inputOption("option3", "value3", output(model(modelList("colors", modelValue("blue")))))));

        var context = new Context()
                .externalValues(Map.of("enum-input", "value2"));

        var values = new ArrayList<String>();
        invoke(step, context, visitor(n -> values.add(n.value().getString())));
        assertThat(values, is(List.of(("green"))));
    }

    @Test
    void testListOptions() {
        var step = step("step",
                inputList("list-input", b -> b.attribute("default", ""),
                        inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                        inputOption("option2", "value2", output(model(modelList("colors", modelValue("green"))))),
                        inputOption("option3", "value3", output(model(modelList("colors", modelValue("blue")))))));

        var context = new Context()
                .externalValues(Map.of("list-input", "value1,value3"));
        var values = new ArrayList<String>();
        invoke(step, context, visitor(n -> values.add(n.value().getString())));
        assertThat(values, is(List.of("red", "blue")));
    }

    @Test
    void testDefaultValueSubstitutions1() {
        var step = step("step", inputText("text-input4")
                .attribute("default", "${foo}")
                .attribute("optional", "true"));
        var context = new Context()
                .externalValues(Map.of("foo", "bar"));
        invoke(step, context);

        var value = context.scope().get("text-input4").value();
        assertThat(value.asString().orElse(null), is("bar"));
    }

    @Test
    void testDefaultValueSubstitutions2() {
        var step = step("step",
                variables(variableText("input1.default-input2", "value2")),
                inputBoolean("input1", inputEnum("input2", b -> b
                                .attribute("default", "${default-input2}")
                                .attribute("optional", "true"),
                        inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                        inputOption("option2", "value2", output(model(modelList("colors", modelValue("green"))))))));

        var context = new Context()
                .externalValues(Map.of("input1", "true"));

        var values = new ArrayList<String>();
        invoke(step, context, visitor(n -> values.add(n.value().getString())));
        assertThat(values, is(List.of(("green"))));
    }

    @Test
    void testExternalDefaultValueSubstitutions() {
        var context = new Context()
                .externalDefaults(Map.of("text-input5", "${foo}"))
                .externalValues(Map.of("foo", "bar"));

        var step = step("step", inputText("text-input5")
                .attribute("default", "foo")
                .attribute("optional", "true"));
        invoke(step, context);

        var value = context.scope().get("text-input5").value();
        assertThat(value.asString().orElse(null), is("bar"));
    }

    @Test
    void testInvalidEnumExternalValue() {
        var step = step("step", inputEnum("enum-input", inputOption("option1", "value1")));
        var context = new Context().externalValues(Map.of("enum-input", ""));
        var ex = assertThrows(InvocationException.class, () -> invoke(step, context));
        assertThat(ex.getCause(), is(instanceOf(InvalidInputException.class)));
        assertThat(ex.getCause().getMessage(), is("Invalid input: enum-input=''"));
    }

    @Test
    void testEnumIgnoreCase() {
        var step = step("step",
                inputEnum("enum-input2", b -> b.attribute("default", "value1"),
                        inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                        inputOption("option2", "value2", output(model(modelList("colors", modelValue("blue")))))));

        var context = new Context()
                .externalValues(Map.of("enum-input2", "VALUE2"));

        var values = new ArrayList<String>();
        invoke(step, context, visitor(n -> values.add(n.value().getString())));
        assertThat(values, is(List.of(("blue"))));
    }

    @Test
    void testEnumDefaultIgnoreCase() {
        var step = step("step",
                inputEnum("enum-input3", b -> b
                                .attribute("default", "VALUE2")
                                .attribute("optional", "true"),
                        inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                        inputOption("option2", "value2", output(model(modelList("colors", modelValue("blue")))))));

        var context = new Context();

        var values = new ArrayList<String>();
        invoke(step, context, visitor(n -> values.add(n.value().getString())));
        assertThat(values, is(List.of(("blue"))));
    }

    @Test
    void testListIgnoreCase() {
        var step = step("step",
                inputList("list-input", b -> b.attribute("default", "value1"),
                        inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                        inputOption("option1", "value2", output(model(modelList("colors", modelValue("green"))))),
                        inputOption("option2", "value3", output(model(modelList("colors", modelValue("blue")))))));

        var context = new Context()
                .externalValues(Map.of("list-input", "VALUE2,VALUE3"));

        var values = new ArrayList<String>();
        invoke(step, context, visitor(n -> values.add(n.value().getString())));
        assertThat(values, is(List.of("green", "blue")));
    }

    @Test
    void testListDefaultIgnoreCase() {
        var step = step("step",
                inputList("list-input", b -> b
                                .attribute("default", "VALUE2,VALUE3")
                                .attribute("optional", "true"),
                        inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                        inputOption("option1", "value2", output(model(modelList("colors", modelValue("green"))))),
                        inputOption("option2", "value3", output(model(modelList("colors", modelValue("blue")))))));

        var context = new Context();

        var values = new ArrayList<String>();
        invoke(step, context, visitor(n -> values.add(n.value().getString())));
        assertThat(values, is(List.of("green", "blue")));
    }

    @Test
    void testGlobalInputs() {
        var nested2 = inputEnum("nested", b -> b.attribute("default", "value1"),
                inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                inputOption("option2", "value2", output(model(modelList("colors", modelValue("blue"))))));

        var nested1 = inputEnum("nested-local", b -> b.attribute("default", "value1"),
                inputOption("option1", "value1", output(model(modelList("style", modelValue("plain"))))),
                inputOption("option2", "value2", nested2));

        var nestedGlobal = inputEnum("nested-global", b -> b
                        .attribute("default", "value1")
                        .attribute("global", "true"),
                inputOption("option1", "value1", nested1));

        var global = step("step",
                inputEnum("global", b -> b
                                .attribute("default", "value1")
                                .attribute("global", "true"),
                        inputOption("option1", "value1", nestedGlobal)));

        var context = new Context();

        context.scope()
                .getOrCreate("global", false, Visibility.GLOBAL)
                .value(Value.of("value1"), ValueKind.EXTERNAL)
                .scope()
                .getOrCreate("nested-global", false, Visibility.GLOBAL)
                .value(Value.of("value1"), ValueKind.EXTERNAL)
                .scope()
                .getOrCreate("nested-local", false, Visibility.LOCAL)
                .value(Value.of("value2"), ValueKind.EXTERNAL)
                .scope()
                .getOrCreate("nested", false, Visibility.LOCAL)
                .value(Value.of("value2"), ValueKind.EXTERNAL);

        var values = new ArrayList<String>();
        invoke(global, context, visitor(n -> values.add(n.value().getString())));
        assertThat(values, is(List.of("blue")));
    }

    @Test
    void testInvalidGlobalInputs() {
        var invalidGlobal = inputEnum("invalid-global", b -> b
                        .attribute("default", "value1")
                        .attribute("optional", "true")
                        .attribute("global", "true"),
                inputOption("option1", "value1", output(model(modelList("colors", modelValue("red"))))),
                inputOption("option2", "value2", output(model(modelList("colors", modelValue("blue"))))));

        var nested = inputEnum("nested", b -> b.attribute("default", "value1"),
                inputOption("option1", "value1", invalidGlobal));

        var global = step("step",
                inputEnum("global", b -> b
                                .attribute("default", "value1")
                                .attribute("global", "true"),
                        inputOption("option1", "value1", nested)));

        var context = new Context();
        context.scope()
                .getOrCreate("global")
                .value(Value.of("value1"), ValueKind.EXTERNAL)
                .scope()
                .getOrCreate("global", false, Visibility.GLOBAL)
                .getOrCreate("nested", false, Visibility.LOCAL)
                .value(Value.of("value1"), ValueKind.EXTERNAL);

        var ex = assertThrows(InvocationException.class, () -> invoke(global, context));
        assertThat(ex.getCause(), is(instanceOf(IllegalStateException.class)));
        assertThat(ex.getCause().getMessage(), endsWith("parent input is not global"));
    }

    @Test
    void testSingleValidation() {
        var node = step("step",
                validation("lower-case", "rule for lower case",
                        regex("^[a-z]+$")),
                inputText("text")
                        .attribute("default", "")
                        .attribute("validations", List.of("lower-case")));

        var context = new Context()
                .externalValues(Map.of("text", "FOO"));

        var ex = assertThrows(InvocationException.class, () -> invoke(node, context));
        assertThat(ex.getCause(), is(instanceOf(InputValidationException.class)));
        assertThat(normalizeNewLines(ex.getCause().getMessage()), is("Invalid input: text='FOO', rules:\n\t^[a-z]+$"));
    }

    @Test
    void testMultiValidation() {
        var lowerCaseRule = "^[a-z]+$";
        var pkgRule = "^[a-z][a-z0-9_]*(\\.[a-z0-9_]+)+[0-9a-z_]$";
        var dummyRule = ".";

        var step = step("step",
                validation("lower-case", "lower case rule", regex(lowerCaseRule)),
                validation("package", "package rule", regex(lowerCaseRule), regex(pkgRule), regex(dummyRule)),
                validation("dummy", "dummy", regex(dummyRule)),
                inputText("text")
                        .attribute("default", "")
                        .attribute("validations", List.of("package")));

        var context = new Context()
                .externalValues(Map.of("text", "my.package.name"));

        var ex = assertThrows(InvocationException.class, () -> invoke(step, context));
        assertThat(ex.getCause(), is(instanceOf(InputValidationException.class)));
        assertThat(normalizeNewLines(ex.getCause().getMessage()),
                is("Invalid input: text='my.package.name', rules:\n\t^[a-z]+$\n\t."));
    }

    @Test
    void testOverride() {
        var step = step("step",
                output(model(modelValue("foo", "foo1"), modelValue("foo", "foo2")
                        .attribute("override", "true"))));

        var model = resolveModel(step, new Context());
        var root = model.root();
        var foo = root.get("foo");

        assertThat(foo, is(not(nullValue())));
        assertThat(foo, is(instanceOf(TemplateModel.Value.class)));
        assertThat(((TemplateModel.Value) foo).value(), is("foo2"));
    }

    @Test
    void testBatchInputEnumWithSingleOptionAndDefault() {
        var step = step("step",
                inputEnum("enum-input1", b -> b.attribute("default", "value1"),
                        inputOption("option1", "value1")));

        var context = new Context();
        ScriptInvoker.invoke(step, context, new BatchResolver(context));
        var value = context.scope().get("enum-input1").value();
        assertThat(value.asString().orElse(null), is("value1"));
    }

    @Test
    void testBooleanWithEmptyResponse() {
        var step = step("step", inputBoolean("boolean-input1")
                .attribute("default", "true"));

        var context = prompt(step, "");

        var value = context.scope().get("boolean-input1").value();
        assertThat(value.asBoolean().orElse(false), is(true));
    }

    @Test
    void testBooleanWithEmptyResponse2() {
        var step = step("step", inputBoolean("boolean-input2")
                .attribute("default", "false"));

        var context = prompt(step, "");

        var value = context.scope().get("boolean-input2").value();
        assertThat(value.asBoolean().orElse(false), is(false));
    }

    @Test
    void testInputBoolean() {
        var step = step("step", inputBoolean("boolean-input3")
                .attribute("default", "false"));

        var context = prompt(step, "NO");

        var value = context.scope().get("boolean-input3").value();

        assertThat(value.isEmpty(), is(false));
        assertThat(value.getBoolean(), is(false));
    }

    @Test
    void testInputListWithEmptyResponse() {
        var step = step("step",
                inputList("list-input1", b -> b.attribute("default", "value1"),
                        inputOption("option1", "value1"),
                        inputOption("option2", "value2")));

        var context = prompt(step, "");

        var value = context.scope().get("list-input1").value();
        assertThat(value.asList().orElse(List.of()), is(List.of("value1")));
    }

    @Test
    void testInputListWithEmptyResponseMultipleDefault() {
        var step = step("step",
                inputList("list-input2", b -> b.attribute("default", "value1,value2"),
                        inputOption("option1", "value1"),
                        inputOption("option2", "value2")));

        var context = prompt(step, "");

        var value = context.scope().get("list-input2").value();
        assertThat(value.asList().orElse(List.of()), is(List.of("value1", "value2")));
    }

    @Test
    void testInputList() {
        var step = step("step",
                inputList("list-input3", b -> b.attribute("default", ""),
                        inputOption("option1", "value1"),
                        inputOption("option2", "value2"),
                        inputOption("option3", "value3")));

        var context = prompt(step, "1 3");

        var value = context.scope().get("list-input3").value();
        assertThat(value.asList().orElse(List.of()), is(List.of("value1", "value3")));
    }

    @Test
    void testInputListResponseDuplicate() {
        var step = step("step",
                inputList("list-input4", b -> b.attribute("default", ""),
                        inputOption("option1", "value1"),
                        inputOption("option2", "value2"),
                        inputOption("option3", "value3")));

        var context = prompt(step, "1 3 3 1");

        var value = context.scope().get("list-input4").value();
        assertThat(value.asList().orElse(List.of()), is(List.of("value1", "value3")));
    }

    @Test
    void testInputEnumWithEmptyResponse() {
        var step = step("step",
                inputEnum("enum-input1", b -> b.attribute("default", "value1"),
                        inputOption("option1", "value1"),
                        inputOption("option2", "value2")));

        var context = prompt(step, "");

        var value = context.scope().get("enum-input1").value();
        assertThat(value.asString().orElse(null), is("value1"));
    }

    @Test
    void testInputEnumWithSingleOptionAndDefault() {
        var step = step("step",
                inputEnum("enum-input1", b -> b.attribute("default", "value1"),
                        inputOption("option1", "value1")));

        var context = prompt(step, "2");

        var value = context.scope().get("enum-input1").value();
        assertThat(value.asString().orElse(null), is("value1"));
    }

    @Test
    void testInputEnum() {
        var step = step("step",
                inputEnum("enum-input2", b -> b.attribute("default", "value1"),
                        inputOption("option1", "value1"),
                        inputOption("option2", "value2"),
                        inputOption("option3", "value3")));

        var context = prompt(step, "2");

        var value = context.scope().get("enum-input2").value();
        assertThat(value.asString().orElse(null), is("value2"));
    }

    @Test
    void testInputTextWithEmptyResponseNoDefault() {
        var step = step("step", inputText("text-input1"));

        var context = prompt(step, "");

        var value = context.scope().get("text-input1").value();
        assertThat(value.isEmpty(), is(true));
    }

    @Test
    void testInputTextWithEmptyResult() {
        var step = step("step", inputText("text-input2")
                .attribute("default", "value1"));

        var context = prompt(step, "");

        var value = context.scope().get("text-input2").value();
        assertThat(value.asString().orElse(null), is("value1"));
    }

    @Test
    void testInputText() {
        var step = step("step", inputText("text-input3")
                .attribute("default", "value1"));

        var context = prompt(step, "not-value1");

        var value = context.scope().get("text-input3").value();
        assertThat(value.asString().orElse(null), is("not-value1"));
    }

    @Test
    void testPromptsShareInput() {
        var step = step("step",
                inputText("text-input1"),
                inputText("text-input2"));

        var context = prompt(step, "first\nsecond\n");

        assertThat(context.scope().get("text-input1").value().asString().orElse(null), is("first"));
        assertThat(context.scope().get("text-input2").value().asString().orElse(null), is("second"));
    }

    @Test
    void testExternalDefault() {
        var step = step("step", inputText("text-input3")
                .attribute("default", "value1"));

        var context = new Context();
        context.externalDefaults(Map.of("text-input3", "value2"));

        prompt(step, "", context);

        var value = context.scope().get("text-input3").value();
        assertThat(value.asString().orElse(null), is("value2"));
    }

    @Test
    void testInputEnumWithSingleOptionAndDefault2() {
        var step = step("step",
                inputEnum("enum-input1", b -> b.attribute("default", "value1"),
                        inputOption("option1", "value1")));

        var context = new Context();
        context.externalDefaults(Map.of("text-input3", "value2"));

        var steps = new ArrayList<Node>();
        var resolver = new InteractiveResolver(context) {
            @Override
            protected void onVisitStep(Node step) {
                steps.add(step);
                super.onVisitStep(step);
            }
        };
        Console.runWith(Console.quiet(), () -> ScriptInvoker.invoke(step, context, resolver));

        assertThat(steps, is(empty()));
    }

    private final String VALIDATION_ALL_IN_ONE = "/resolver/validations-all-in-one.xml";
    private final String VALIDATION_EXEC = "/resolver/archetype-base.xml";

    @ParameterizedTest
    @ValueSource(strings = {VALIDATION_ALL_IN_ONE, VALIDATION_EXEC})
    void testSuccessfulValidation(String path) {
        var context = createContext()
                .externalValues(Map.of(
                        "input1", "foo",
                        "input2", "FOO"));

        invoke(path, context);
    }

    @ParameterizedTest
    @CsvSource({
            "foo,dummy,^[A-Z]+$",
            "foo,A,[^A]+",
            "foo,B,[^B]+",
            "foo,C,[^C]+"})
    void testRegexException(String input1, String input2, String regex) {
        var context = createContext()
                .externalValues(Map.of(
                        "input1", input1,
                        "input2", input2));

        var ex = assertThrows(InvocationException.class, () -> invoke(VALIDATION_EXEC, context));
        assertThat(ex.getCause(), is(instanceOf(InputValidationException.class)));
        assertThat(ex.getCause().getMessage(), containsString(input2));
        assertThat(ex.getCause().getMessage(), containsString(regex));
    }

    static Node load(String path) {
        return Script.load(resourceAsPath(path, InputResolverTest.class));
    }

    Context createContext() {
        var context = new Context();
        context.pushCwd(location(InputResolverTest.class).resolve("resolver"));
        return context;
    }

    static Context prompt(Node node, String userInput) {
        return prompt(node, userInput, new Context());
    }

    static Context prompt(Node node, String userInput, Context context) {
        var console = Console.builder()
                .input(Console.Input.create(new ByteArrayInputStream((userInput == null ? "" : userInput).getBytes(UTF_8))))
                .build();
        Console.runWith(console, () -> ScriptInvoker.invoke(node, context, new InteractiveResolver(context)));
        return context;
    }

    static String promptOutput(Node node, boolean ansi) {
        var output = new ByteArrayOutputStream();
        var console = Console.builder()
                .input(Console.Input.create(new ByteArrayInputStream(System.lineSeparator().getBytes(UTF_8))))
                .output(Console.Output.create(output, ansi ? Ansi.ansi() : Ansi.plain()))
                .error(Console.Output.create(output, ansi ? Ansi.ansi() : Ansi.plain()))
                .build();
        var context = new Context();
        Console.runWith(console, () -> ScriptInvoker.invoke(node, context, new InteractiveResolver(context)));
        return output.toString(UTF_8);
    }

    static void invoke(String path, Context context) {
        ScriptInvoker.invoke(load(path), context, new BatchResolver(context));
    }

    static void invoke(Node node, Context context) {
        ScriptInvoker.invoke(node, context, new BatchResolver(context));
    }

    static void invoke(Node node, Context context, Visitor visitor) {
        ScriptInvoker.invoke(node, context, new BatchResolver(context), visitor);
    }

    static TemplateModel resolveModel(Node scope, Context context) {
        var model = new TemplateModel(context);
        ScriptInvoker.invoke(scope, context, new BatchResolver(context), model);
        return model;
    }

    static Visitor visitor(Consumer<Node> consumer) {
        return (node) -> {
            if (node.kind() == Node.Kind.MODEL_VALUE) {
                consumer.accept(node);
            }
            return true;
        };
    }
}
