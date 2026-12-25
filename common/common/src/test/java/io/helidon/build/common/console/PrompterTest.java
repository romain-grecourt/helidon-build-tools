/*
 * Copyright (c) 2024, 2026 Oracle and/or its affiliates.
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
package io.helidon.build.common.console;

import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.util.List;

import org.junit.jupiter.api.Test;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;

class PrompterTest {
    @Test
    void testPromptWithDefaultAnswer() {
        var output = new ByteArrayOutputStream();
        var answer = "/tmp/app(test)/demo";
        var result = Console.callWith(console("\n", output), () -> Prompter.prompt("Enter the path", answer));
        assertThat(result, is(answer));
        assertThat(output.toString(UTF_8), containsString("(default: " + answer + ")"));
    }

    @Test
    void testPromptWithValidator() {
        var input = console("validInput\n");
        var result = Console.callWith(input, () -> Prompter.prompt("Enter valid input", null, "validInput"::equals));
        assertThat(result, is("validInput"));
    }

    @Test
    void testPromptSelection() {
        var output = new ByteArrayOutputStream();
        var options = List.of("Option (one) text", "Option 2", "Option 3");
        var result = Console.callWith(console("2\n", output), () -> Prompter.prompt("Choose an option", options, 0));
        assertThat(result, is(1));
        assertThat(output.toString(UTF_8), containsString("  (1) Option (one) text "));
    }

    @Test
    void testPromptYesNo() {
        var result = Console.callWith(console("y\n"), () -> Prompter.promptYesNo("Do you agree?", false));
        assertThat(result, is(true));
    }

    @Test
    void testPromptsShareReader() {
        Console.runWith(console("first\nsecond\n"), () -> {
            assertThat(Prompter.prompt("First", null), is("first"));
            assertThat(Prompter.prompt("Second", null), is("second"));
        });
    }

    private static Console console(String input) {
        return console(input, OutputStream.nullOutputStream());
    }

    private static Console console(String input, OutputStream output) {
        return Console.builder()
                .input(input)
                .output(output)
                .build();
    }
}
