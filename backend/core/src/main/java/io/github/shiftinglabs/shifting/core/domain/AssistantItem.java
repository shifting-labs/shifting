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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import lombok.AccessLevel;
import lombok.Builder;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * One entry in an assistant conversation: the user's message, the assistant's reply, what an action left, a list, a draft, a rule, a
 * preference or pull request rules the assistant showed, why a reply failed, or what a task the conversation asked for reported back.
 *
 * @param text the user's words, the reply's Markdown, a receipt's or a report's line, a list's or a draft's title, the data behind an
 *         offered rule, an offered preference's sentence, offered pull request rules one a line, an offered comment, or the failure's reason
 * @param visible a message's cards on screen when it was sent
 * @param onScreen a message's ref of the page the user was looking at
 * @param key a message's sender key, retained by its OPEN receipt for device ownership, or a reply's key to a task for deduplication
 * @param targets where each ref a reply names opens, only refs the conversation served; or the one pull request an offered comment goes to
 * @param notReady whether a failure is the model not being ready, which Settings fixes
 * @param receipt what a receipt's action was, and what it opens
 * @param list a list's style and refs, never its rows' text
 * @param draft a draft's repository and description
 * @param report which of a task's notices a report tells, and the task
 * @param rule an offered rule's file, which only the user's click saves
 * @param standards where offered pull request rules apply
 * @param ask a message asked in the browser: the pages it is about and the text selected there
 * @param questionId the original question a reply answers, even if another message was queued before the reply arrived
 * @param read what a reply read to answer, such as "Read this page · Checked owner/repository#12"
 * @param slack where an offered Slack message would go, which only the user's Send posts
 * @param calendar an event, a move or an email offered from the Calendar, which only the user's click sends
 * @param intent what the user picked a message to do: only answer, start a task, or go on with the task on screen; empty leaves it to
 *         the assistant
 * @param files what the user added to a message, or what a drafted task starts with
 */
@Builder(builderClassName = "Draft", builderMethodName = "", toBuilder = true, access = AccessLevel.PRIVATE)
public record AssistantItem(
        String id,
        String conversationId,
        Instant at,
        Kind kind,
        String text,
        List<String> visible,
        Optional<String> onScreen,
        Optional<String> key,
        Map<String, AgendaTarget> targets,
        boolean notReady,
        Optional<AssistantReceipt> receipt,
        Optional<AssistantList> list,
        Optional<AssistantDraft> draft,
        Optional<AssistantReport> report,
        Optional<String> rule,
        Optional<AssistantStandards> standards,
        Optional<AssistantAsk> ask,
        Optional<String> read,
        Optional<AssistantSlackSend> slack,
        Optional<AssistantCalendarOffer> calendar,
        Optional<Intent> intent,
        Optional<AssistantTaskDraft> taskDraft,
        Optional<AssistantTarget> target,
        Optional<String> questionId,
        List<AssistantFile> files)
{
    public enum Kind
    {
        USER, REPLY, RECEIPT, FAILURE, LIST, DRAFT, REPORT, RULE, PREFERENCE, STANDARDS, SLACK, CALENDAR, TASK_DRAFT, COMMENT
    }

    /** What the user picked a message to do, from the bar's choices. */
    public enum Intent
    {
        /** Only an answer: the reply acts on nothing. */
        ANSWER,
        /** A new task on the user's words. */
        TASK,
        /** The next turn of the task on screen. */
        THIS_TASK,
        /** A task drafted with the assistant's notes for the user to look over, which only their Start button starts. */
        BRIEF
    }

    public AssistantItem
    {
        checkText(id, "id");
        checkText(conversationId, "conversationId");
        requireNonNull(at, "at is null");
        requireNonNull(kind, "kind is null");
        requireNonNull(text, "text is null");
        visible = ImmutableList.copyOf(visible);
        requireNonNull(onScreen, "onScreen is null");
        requireNonNull(key, "key is null");
        targets = ImmutableMap.copyOf(targets);
        requireNonNull(receipt, "receipt is null");
        checkArgument(receipt.isPresent() == (kind == Kind.RECEIPT), "only a receipt carries its action");
        checkArgument(list.isPresent() == (kind == Kind.LIST), "only a list carries its refs");
        checkArgument(draft.isPresent() == (kind == Kind.DRAFT), "only a draft carries its description");
        checkArgument(report.isPresent() == (kind == Kind.REPORT), "only a report carries its notice");
        checkArgument(rule.isPresent() == (kind == Kind.RULE), "only an offered rule carries its file");
        checkArgument(standards.isPresent() == (kind == Kind.STANDARDS), "only offered pull request rules carry where they apply");
        checkArgument(ask.isEmpty() || kind == Kind.USER, "only a message asks about pages");
        checkArgument(questionId.isEmpty() || kind == Kind.REPLY, "only a reply identifies a question");
        checkArgument(read.isEmpty() || kind == Kind.REPLY, "only a reply says what it read");
        checkArgument(requireNonNull(slack, "slack is null").isPresent() == (kind == Kind.SLACK), "only an offered Slack message carries where it goes");
        checkArgument(requireNonNull(calendar, "calendar is null").isPresent() == (kind == Kind.CALENDAR), "only a Calendar offer carries its values");
        checkArgument(requireNonNull(intent, "intent is null").isEmpty() || kind == Kind.USER, "only a message carries what the user picked it to do");
        checkArgument(requireNonNull(taskDraft, "taskDraft is null").isPresent() == (kind == Kind.TASK_DRAFT), "only a task draft carries where it runs");
        checkArgument(requireNonNull(target, "target is null").isEmpty() || kind == Kind.USER, "only a message points at something");
        checkArgument(kind != Kind.COMMENT || targets.size() == 1, "an offered comment names its one pull request");
        // An item stored before messages took files has none.
        files = files == null ? ImmutableList.of() : ImmutableList.copyOf(files);
        checkArgument(files.isEmpty() || kind == Kind.USER || kind == Kind.TASK_DRAFT, "only a message or a task draft carries files");
    }

    /** An item without files. */
    public AssistantItem(String id, String conversationId, Instant at, Kind kind, String text, List<String> visible, Optional<String> onScreen, Optional<String> key,
            Map<String, AgendaTarget> targets, boolean notReady, Optional<AssistantReceipt> receipt, Optional<AssistantList> list, Optional<AssistantDraft> draft,
            Optional<AssistantReport> report, Optional<String> rule, Optional<AssistantStandards> standards, Optional<AssistantAsk> ask, Optional<String> read,
            Optional<AssistantSlackSend> slack, Optional<AssistantCalendarOffer> calendar, Optional<Intent> intent, Optional<AssistantTaskDraft> taskDraft,
            Optional<AssistantTarget> target, Optional<String> questionId)
    {
        this(id, conversationId, at, kind, text, visible, onScreen, key, targets, notReady, receipt, list, draft, report, rule, standards, ask, read, slack, calendar, intent,
                taskDraft, target, questionId, ImmutableList.of());
    }

    public AssistantItem withFiles(List<AssistantFile> files)
    {
        return toBuilder().files(files).build();
    }

    /** The item as a view shows it: a page's text and pointed-at code stay with the message, out of every poll. */
    public AssistantItem withoutPageText()
    {
        return ask.isEmpty() && target.flatMap(AssistantTarget::excerpt).isEmpty() ? this
                : toBuilder().ask(ask.map(AssistantAsk::withoutText)).target(target.map(AssistantTarget::withoutExcerpt)).build();
    }

    /** A new item with only its words; each kind below adds the one part it carries. */
    private static Draft item(String conversationId, Instant at, Kind kind, String text)
    {
        return new Draft()
                .id(UUID.randomUUID().toString())
                .conversationId(conversationId)
                .at(at)
                .kind(kind)
                .text(text)
                .visible(ImmutableList.of())
                .onScreen(Optional.empty())
                .key(Optional.empty())
                .targets(ImmutableMap.of())
                .receipt(Optional.empty())
                .list(Optional.empty())
                .draft(Optional.empty())
                .report(Optional.empty())
                .rule(Optional.empty())
                .standards(Optional.empty())
                .ask(Optional.empty())
                .read(Optional.empty())
                .slack(Optional.empty())
                .calendar(Optional.empty())
                .intent(Optional.empty())
                .taskDraft(Optional.empty())
                .target(Optional.empty())
                .questionId(Optional.empty())
                .files(ImmutableList.of());
    }

    public static AssistantItem user(String conversationId, Instant at, String text, List<String> visible, Optional<String> onScreen, String key)
    {
        return user(conversationId, at, text, visible, onScreen, key, Optional.empty());
    }

    public static AssistantItem user(String conversationId, Instant at, String text, List<String> visible, Optional<String> onScreen, String key, Optional<AssistantAsk> ask)
    {
        return user(conversationId, at, text, visible, onScreen, key, ask, Optional.empty());
    }

    public static AssistantItem user(String conversationId, Instant at, String text, List<String> visible, Optional<String> onScreen, String key, Optional<AssistantAsk> ask,
            Optional<Intent> intent)
    {
        return user(conversationId, at, text, visible, onScreen, key, ask, intent, Optional.empty());
    }

    /**
     * @param target what the user pointed at from the bar
     */
    public static AssistantItem user(String conversationId, Instant at, String text, List<String> visible, Optional<String> onScreen, String key, Optional<AssistantAsk> ask,
            Optional<Intent> intent, Optional<AssistantTarget> target)
    {
        return item(conversationId, at, Kind.USER, text)
                .visible(visible)
                .onScreen(onScreen)
                .key(Optional.of(key))
                .ask(ask)
                .intent(intent)
                .target(target)
                .build();
    }

    public static AssistantItem reply(String conversationId, Instant at, String text, Map<String, AgendaTarget> targets)
    {
        return reply(conversationId, at, text, targets, Optional.empty(), Optional.empty());
    }

    public static AssistantItem reply(String conversationId, Instant at, String text, Map<String, AgendaTarget> targets, Optional<String> read, Optional<String> questionId)
    {
        return item(conversationId, at, Kind.REPLY, text).targets(targets).read(read).questionId(questionId).build();
    }

    public static AssistantItem receipt(String conversationId, Instant at, String text, AssistantReceipt receipt)
    {
        return item(conversationId, at, Kind.RECEIPT, text).receipt(Optional.of(receipt)).build();
    }

    /** A reply-to-task receipt or an OPEN receipt under the original sender's key. */
    public static AssistantItem receipt(String conversationId, Instant at, String text, AssistantReceipt receipt, String key)
    {
        return item(conversationId, at, Kind.RECEIPT, text).receipt(Optional.of(receipt)).key(Optional.of(key)).build();
    }

    public static AssistantItem list(String conversationId, Instant at, String title, AssistantList list)
    {
        return item(conversationId, at, Kind.LIST, title).list(Optional.of(list)).build();
    }

    public static AssistantItem draft(String conversationId, Instant at, String title, AssistantDraft draft)
    {
        return item(conversationId, at, Kind.DRAFT, title).draft(Optional.of(draft)).build();
    }

    /** A task the assistant drafted on the user's words, which are its text; only the user's Start button starts it. */
    public static AssistantItem taskDraft(String conversationId, Instant at, String words, AssistantTaskDraft draft)
    {
        return item(conversationId, at, Kind.TASK_DRAFT, words).taskDraft(Optional.of(draft)).build();
    }

    /** A rule the assistant offers with the data behind it; saving it is the user's click. */
    public static AssistantItem rule(String conversationId, Instant at, String why, String rule)
    {
        return item(conversationId, at, Kind.RULE, why).rule(Optional.of(rule)).build();
    }

    /** A Slack message the assistant offers to send, in its exact words; only the user's Send posts it. */
    public static AssistantItem slack(String conversationId, Instant at, String words, AssistantSlackSend send)
    {
        return item(conversationId, at, Kind.SLACK, words).slack(Optional.of(send)).build();
    }

    /** A comment the assistant offers on a pull request, in words the user did not write; only the user's Post sends it. */
    public static AssistantItem comment(String conversationId, Instant at, String body, String ref, AgendaTarget pullRequest)
    {
        return item(conversationId, at, Kind.COMMENT, body).targets(ImmutableMap.of(ref, pullRequest)).build();
    }

    /** An event, a move or an email offered from the Calendar, in its exact values; only the user's click sends it. */
    public static AssistantItem calendar(String conversationId, Instant at, AssistantCalendarOffer offer)
    {
        return item(conversationId, at, Kind.CALENDAR, offer.title()).calendar(Optional.of(offer)).build();
    }

    /** A standing choice the user stated, which the assistant offers to keep as a Global skill; saving it is the user's click. */
    public static AssistantItem preference(String conversationId, Instant at, String sentence)
    {
        return item(conversationId, at, Kind.PREFERENCE, sentence).build();
    }

    /** Pull request rules the user described, which the assistant offers to keep for briefs to check; saving them is the user's click. */
    public static AssistantItem standards(String conversationId, Instant at, List<String> rules, AssistantStandards where)
    {
        checkArgument(!rules.isEmpty(), "pull request rules are empty");
        return item(conversationId, at, Kind.STANDARDS, String.join("\n", rules)).standards(Optional.of(where)).build();
    }

    public static AssistantItem failure(String conversationId, Instant at, String reason, boolean notReady)
    {
        return item(conversationId, at, Kind.FAILURE, reason).notReady(notReady).build();
    }
}
