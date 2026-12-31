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

package io.helidon.build.common.console;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;

/**
 * Console prompts for text and selections.
 */
public final class Prompter {
    private static final Console CONSOLE = Console.global();
    private static final Predicate<String> NO_VALIDATION = input -> true;

    private Prompter() {
    }

    /**
     * Prompt a text value.
     *
     * @param question question printed on the prompt
     * @param defaultAnswer default response, or {@code null} to keep prompting for input
     * @param validator test for response validity
     * @return user input or defaultAnswer if none
     */
    public static String prompt(String question, String defaultAnswer, Predicate<String> validator) {
        Objects.requireNonNull(question);
        Objects.requireNonNull(validator);
        while (true) {
            try {
                if (defaultAnswer == null) {
                    CONSOLE.out().render("$(bold %s): ", question);
                } else {
                    CONSOLE.out().render("$(bold %s) (default: $(bold,blue %s)): ", question, defaultAnswer);
                }
                CONSOLE.out().flush();
                String response = CONSOLE.in().readLine();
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
     * @param defaultResponse default response, or {@code null} to keep prompting for input
     * @return user input
     */
    public static String prompt(String question, String defaultResponse) {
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
    public static int prompt(String question, List<String> options, int defaultOption) {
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
    public static int prompt(String question, String[] options, int defaultOption) {
        Objects.checkIndex(defaultOption, options.length);
        CONSOLE.out().render("$(bold %s)%n", question);
        for (int i = 0; i < options.length; i++) {
            CONSOLE.out().render("$(bold,blue   (%d\\) %s )%n", i + 1, options[i]);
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
    public static boolean promptYesNo(String question, boolean defaultOption) {
        String defaultResponse = defaultOption ? "y" : "n";
        String response = prompt(question, defaultResponse, Prompter::validateYesNo);
        return response.equalsIgnoreCase("y");
    }

    private static boolean validateYesNo(String input) {
        return input.equalsIgnoreCase("y") || input.equalsIgnoreCase("n");
    }
}
