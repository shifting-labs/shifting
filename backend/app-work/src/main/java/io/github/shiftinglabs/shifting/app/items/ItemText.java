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
package io.github.shiftinglabs.shifting.app.items;

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.core.domain.WorkRef;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static java.util.stream.Collectors.joining;

/** How items read in an answer. */
final class ItemText
{
    private static final int TITLE = 200;
    private static final int ABOUT = 300;
    private static final int LABELS = 20;
    private static final Map<String, String> KINDS = ImmutableMap.<String, String>builder()
            .put(WorkRef.PULL_REQUEST, "pull request")
            .put(WorkRef.ISSUE, "issue")
            .put(WorkRef.TICKET, "ticket")
            .put(WorkRef.TASK, "task")
            .put(WorkRef.WORK_ITEM, "work item")
            .put(WorkRef.EPIC, "Epic")
            .put(WorkRef.PAGE, "web page")
            .put(WorkRef.SLACK, "Slack messages")
            .put(WorkRef.MAIL, "email")
            .put(WorkRef.LINK, "link")
            .buildOrThrow();
    private static final Pattern HIDDEN = Pattern.compile("(?s)<!--.*?(?:-->|\\z)");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    // With its offset, since an agent compares it with times from elsewhere.
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("d MMM yyyy HH:mm xxx", Locale.ENGLISH);

    private ItemText() {}

    static String day(Instant at)
    {
        return DAY.format(at.atZone(ZoneId.systemDefault()));
    }

    static String time(Instant at)
    {
        return TIME.format(at.atZone(ZoneId.systemDefault()));
    }

    /** A name that other people gave. It cannot end the quote and go on as if Shifting said it. */
    static String quoted(String title)
    {
        return "“" + clip(title, TITLE).replace('“', '"').replace('”', '"') + "”";
    }

    /** A thing in a list, by the name that opens it: with its title, kind and state, or with why no more is known. */
    static String line(WorkRef ref)
    {
        return line(ref, TITLE);
    }

    /** The same with a shorter title. */
    static String line(WorkRef ref, int title)
    {
        return ref.name() + (ref.title().isBlank() ? ref.facts().isEmpty() ? "" : " · " + ref.facts() : " " + quoted(clip(ref.title(), title)) + " · " + clip(about(ref), ABOUT));
    }

    /** Its kind and state, such as "pull request, merged 2 Dec 2026". GitLab marks its requests with "!". */
    static String about(WorkRef ref)
    {
        return (ref.kind().equals(WorkRef.PULL_REQUEST) && ref.name().contains("!") ? "merge request" : KINDS.get(ref.kind()))
                + (ref.facts().isEmpty() ? "" : ", " + ref.facts());
    }

    /** What somebody said, below a line that tells who. Indented, since a text may hold a line that looks the same. */
    static String said(String text)
    {
        return text.strip().indent(2).stripTrailing();
    }

    /** A Markdown text without the comments that its page hides, such as a template's advice to write "Fixes #1234". */
    static String visible(String markdown)
    {
        return HIDDEN.matcher(markdown).replaceAll(" ");
    }

    static String labels(List<String> labels)
    {
        return labels.isEmpty() ? "" : " · labels: " + labels.stream().limit(LABELS).map(ItemText::quoted).collect(joining(", "))
                + (labels.size() > LABELS ? " and " + (labels.size() - LABELS) + " more" : "");
    }

    static String ago(Duration age)
    {
        return age.toHours() >= 48 ? age.toDays() + " days" : age.toMinutes() >= 120 ? age.toHours() + " hours" : Math.max(1, age.toMinutes()) + " min";
    }
}
