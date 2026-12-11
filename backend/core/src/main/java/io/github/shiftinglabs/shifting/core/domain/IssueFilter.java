/*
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
package io.github.shiftinglabs.shifting.core.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

import static java.util.Objects.requireNonNull;
import static java.util.function.Predicate.not;
import static java.util.stream.Collectors.joining;

/**
 * What a list of stored open issues narrows to, matched without regard to letter case: words or a number in the title,
 * the start of the author's login, a label, and an assignee.
 */
public record IssueFilter(String text, Optional<String> author, Optional<String> label, Optional<String> assignee)
{
    public static final IssueFilter NONE = new IssueFilter("", Optional.empty(), Optional.empty(), Optional.empty());

    public IssueFilter
    {
        requireNonNull(text, "text is null");
        requireNonNull(author, "author is null");
        requireNonNull(label, "label is null");
        requireNonNull(assignee, "assignee is null");
    }

    /** Reads a search box as the pull request list does: one `@login` term names the author, the other words the title or `#number`. */
    public static IssueFilter of(String search, Optional<String> label, Optional<String> assignee)
    {
        String[] terms = search.strip().split("\\s+");
        Optional<String> author = Arrays.stream(terms).filter(term -> term.startsWith("@") && term.length() > 1).findFirst();
        String text = Arrays.stream(terms).filter(term -> !term.isEmpty() && !author.equals(Optional.of(term))).collect(joining(" "));
        return new IssueFilter(text, author.map(term -> term.substring(1)), label.filter(not(String::isBlank)), assignee.filter(not(String::isBlank)));
    }

    public boolean isEmpty()
    {
        return text.isEmpty() && author.isEmpty() && label.isEmpty() && assignee.isEmpty();
    }

    public boolean matches(RepositoryIssue issue)
    {
        if (author.isPresent() && !lower(issue.author()).startsWith(lower(author.get()))) {
            return false;
        }
        if (label.isPresent() && issue.labels().stream().noneMatch(label.get()::equalsIgnoreCase)) {
            return false;
        }
        if (assignee.isPresent() && issue.assignees().stream().noneMatch(assignee.get()::equalsIgnoreCase)) {
            return false;
        }
        // A `#number` term matches the number, not digits in another issue's title.
        String number = text.startsWith("#") ? text.substring(1) : text;
        return number.matches("\\d+") ? String.valueOf(issue.number()).startsWith(number) : lower(issue.title()).contains(lower(text));
    }

    private static String lower(String value)
    {
        return value.toLowerCase(Locale.ROOT);
    }
}
