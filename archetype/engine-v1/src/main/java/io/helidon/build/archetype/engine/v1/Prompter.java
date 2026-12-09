/*
 * Copyright (c) 2020, 2026 Oracle and/or its affiliates.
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

package io.helidon.build.archetype.engine.v1;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

import io.helidon.build.common.console.Console;
import io.helidon.build.common.console.ConsoleInput;
import io.helidon.build.common.console.ConsoleOutput;

/**
 * Class Prompter.
 */
public class Prompter {
    private static final Predicate<String> NO_VALIDATION = input -> true;

    private final ConsoleOutput out;
    private final ConsoleInput in;

    /**
     * Create a prompter that reads from stdin.
     */
    public Prompter() {
        this(Console.global());
    }

    /**
     * Create a prompter using the supplied console.
     *
     * @param console console used for input and output
     */
    public Prompter(Console console) {
        Objects.requireNonNull(console, "console is null");
        this.out = console.out();
        this.in = console.in();
    }

    /**
     * Prompt a text value.
     *
     * @param question question printed on the prompt
     * @param defaultAnswer default response, may be {@code null}
     * @param validator test for response validity
     * @return user input or defaultAnswer if none
     */
    public String prompt(String question, String defaultAnswer, Predicate<String> validator) {
        while (true) {
            try {
                if (defaultAnswer == null) {
                    out.render("$(bold %s): ", question);
                } else {
                    out.render("$(bold %s) (default: $(bold,blue %s)): ", question, defaultAnswer);
                }
                out.flush();
                String response = in.readLine();
                if (response == null || response.trim().isEmpty()) {
                    if (defaultAnswer != null) {
                        return defaultAnswer;
                    }
                } else if (validator.test(response)) {
                    return response;
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    /**
     * Prompt a text value.
     *
     * @param question question printed on the prompt
     * @param defaultResponse default response, may be {@code null}
     * @return user input
     */
    public String prompt(String question, String defaultResponse) {
        return prompt(question, defaultResponse, NO_VALIDATION);
    }

    /**
     * Prompt for a selection.
     *
     * @param question question printed on the prompt
     * @param options the set of options that can be selected
     * @param defaultOption the index of the default option
     * @return user input
     */
    public int prompt(String question, List<String> options, int defaultOption) {
        return prompt(question, options.toArray(new String[]{}), defaultOption);
    }

    /**
     * Prompt for a selection.
     *
     * @param question question printed on the prompt
     * @param options the set of options that can be selected
     * @param defaultOption the index of the default option
     * @return user input
     */
    public int prompt(String question, String[] options, int defaultOption) {
        Objects.checkIndex(defaultOption, options.length);
        out.render("$(bold %s)%n", question);
        for (int i = 0; i < options.length; i++) {
            out.render("$(bold,blue   (%d\\) %s )%n", i + 1, options[i]);
        }
        String defaultResponse = Integer.toString(defaultOption + 1);
        String response = prompt("Enter selection", defaultResponse, input -> {
            try {
                int option = Integer.parseInt(input);
                return option > 0 && option <= options.length;
            } catch (NumberFormatException e) {
                return false;
            }
        });
        return Integer.parseInt(response) - 1;
    }

    /**
     * Prompt for a yes no.
     *
     * @param question question printed on the prompt
     * @param defaultOption the default value, {@code true} for "yes"
     * @return user input
     */
    public boolean promptYesNo(String question, boolean defaultOption) {
        String defaultResponse = defaultOption ? "y" : "n";
        String response = prompt(question, defaultResponse, Prompter::validateYesNo);
        return response.equalsIgnoreCase("y");
    }

    private static boolean validateYesNo(String input) {
        return input.equalsIgnoreCase("y") || input.equalsIgnoreCase("n");
    }
}
