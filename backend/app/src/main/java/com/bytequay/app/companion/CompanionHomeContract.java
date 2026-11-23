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
package com.bytequay.app.companion;

import com.bytequay.core.domain.AgendaDay;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/**
 * The phone's Assistant Home: what needs the user, what runs, what got done and what to start, as the Mac stores them. Each option carries
 * the step the Mac takes on the phone user's tap; that step never leaves the Mac.
 */
public final class CompanionHomeContract
{
    private CompanionHomeContract() {}

    /**
     * @param picksDone today's picks no longer open, FYI lines left out as Today leaves them out
     * @param doneToday picks finished today and work delivered today
     */
    public record Home(int version, long generatedAt, String day, Optional<String> summary, int picksDone, int picksTotal, int doneToday, List<Card> cards,
            List<Row> rows, Optional<Recap> recap, List<Line> lines, Optional<Focus> focus, List<Pick> picks)
    {
        public Home
        {
            cards = ImmutableList.copyOf(cards);
            rows = ImmutableList.copyOf(rows);
            lines = ImmutableList.copyOf(lines);
            picks = ImmutableList.copyOf(picks);
        }
    }

    /**
     * One card: a decision or ask that needs the user, or delivered work with a next step.
     *
     * @param kind approval, question, needs, failed, stuck, review, rereview, reply, mention or delivered; a phone leaves out a card whose kind
     *     it doesn't know
     * @param since when it became the user's, which line 1 counts from; empty when that moment is not known, as no wait beats a wrong one
     * @param options the recommended one first
     * @param dismiss Dismiss or Got it, with what it does on the Mac
     * @param draft a drafted reply the user may edit; it posts only on their tap
     * @param answer a question card's answer in the phone user's own words, which the phone offers as a text field; never sent
     */
    public record Card(String id, String kind, Subject subject, @JsonProperty("taskID") Optional<String> taskId, Optional<Long> deadline, Optional<Long> since, String verdict,
            Optional<String> command, List<Fact> facts, List<Option> options, Option dismiss, List<String> context, Optional<String> draft,
            @JsonIgnore Optional<Option> answer)
    {
        public Card
        {
            facts = ImmutableList.copyOf(facts);
            options = ImmutableList.copyOf(options);
            context = ImmutableList.copyOf(context);
            requireNonNull(answer, "answer is null");
        }
    }

    /**
     * @param kind pullRequest, issue or task
     * @param state open, draft, merged or closed for a pull request; open or closed for an issue; running, waiting, failed or done for a task
     * @param ref "owner/repo#41", or the task's title
     * @param title the pull request's or issue's title; a task's ref already is its title
     */
    public record Subject(String kind, String state, String ref, Optional<String> title, @JsonProperty("workspaceID") Optional<String> workspaceId, Optional<Integer> number,
            @JsonProperty("taskID") Optional<String> taskId, @JsonProperty("workItemID") Optional<String> workItemId) {}

    /**
     * @param icon a Lucide icon name
     * @param tone risk, warn, neutral or ok
     */
    public record Fact(String icon, String text, String tone, boolean mono) {}

    /**
     * @param done the receipt's words, such as "Allowed once"
     * @param undoable whether the Mac can really take it back
     * @param opens the phone opens the subject itself and sends nothing
     * @param act what the Mac does on the tap; never sent
     */
    public record Option(String id, String label, String done, Optional<Confirm> confirm, boolean undoable, boolean opens,
            @JsonIgnore Optional<Act> act)
    {
        public Option
        {
            requireNonNull(act, "act is null");
        }
    }

    public record Confirm(String question, String button) {}

    /**
     * A task at work.
     *
     * @param step what it does now
     * @param stuck set when it looks stuck and no card says so
     */
    public record Row(String id, @JsonProperty("taskID") String taskId, String title, Optional<String> step, long startedAt, Optional<Stuck> stuck) {}

    public record Stuck(long since, Optional<Option> action) {}

    public record Recap(String id, String title, long at, List<RecapLine> lines, Option button)
    {
        public Recap
        {
            lines = ImmutableList.copyOf(lines);
        }
    }

    /**
     * @param kind shipped, unblocked, learned or closed
     */
    public record RecapLine(String kind, String text) {}

    /**
     * @param kind shipped, unblocked, learned, closed or fyi
     */
    public record Line(String kind, String text, Optional<String> fact, Optional<Subject> subject) {}

    /**
     * Today's current open pick.
     *
     * @param icon the button's Lucide icon
     */
    public record Focus(String id, String kind, Subject subject, long since, String title, String why, Option button, String icon) {}

    /**
     * @param kind what the pick is: PR, Issue, Task or Work item
     * @param upNext suggested when the pick it follows finished
     */
    public record Pick(String id, String kind, Optional<Subject> subject, String title, String why, boolean upNext) {}

    /** What an option does on the Mac. */
    public sealed interface Act
            permits Decide, Words, StopTurn, Restart, Held, Mark, Carry, GotIt, Start, Review, Pull, ResolveThread, RequestReview, Findings, ResumeReview, Hide {}

    /**
     * Answers a task's card.
     *
     * @param answers the answer to each question, keyed by its text; a blank one takes the phone user's own words
     */
    public record Decide(String approvalId, boolean allow, boolean forTask, Map<String, String> answers)
            implements Act
    {
        public Decide
        {
            answers = ImmutableMap.copyOf(answers);
        }
    }

    /** Sends the task these words, as its composer does; empty words take the phone user's own. */
    public record Words(String workspaceId, String taskId, Optional<String> text)
            implements Act {}

    public record StopTurn(String taskId, String turnId)
            implements Act {}

    /**
     * Stops a stuck turn, then goes on with the task once it has stopped.
     *
     * @param words ByteQuay's own follow-up, which says why it restarted
     */
    public record Restart(String taskId, String turnId, String words)
            implements Act {}

    /** Posts the replies Auto-Review fix holds, or keeps them back. */
    public record Held(String workspaceId, String taskId, boolean post)
            implements Act {}

    /** Marks picks; an empty mark lets stored facts decide again. */
    public record Mark(List<String> refs, Optional<AgendaDay.Mark> mark)
            implements Act
    {
        public Mark
        {
            refs = ImmutableList.copyOf(refs);
        }
    }

    /**
     * Carries a recap's open picks to tomorrow and keeps which ones, or puts those back.
     *
     * @param carried true to set the picks aside, false to put them back
     */
    public record Carry(String recapId, List<String> refs, boolean carried)
            implements Act
    {
        public Carry
        {
            refs = ImmutableList.copyOf(refs);
        }
    }

    /** Clears a pick with Got it, as the Mac's own does, or takes that back. */
    public record GotIt(String ref, boolean seen)
            implements Act {}

    /**
     * Starts the task an item suggests.
     *
     * @param pick a pick whose own step is Start, which starts at most one task a day
     */
    public record Start(String ref, boolean pick)
            implements Act {}

    /** Starts the agent review of a pull request, or runs the open one on what was pushed since. */
    public record Review(String workspaceId, String repo, int number)
            implements Act {}

    /**
     * A write on the pull request, as its page's own control makes it.
     *
     * @param write markReady, markDraft, rerun, mergeBase, rebase or comment
     * @param text a comment's words; the phone user's edit replaces them
     */
    public record Pull(String write, String workspaceId, String repo, int number, Optional<String> text)
            implements Act {}

    /**
     * Resolves a review thread on a pull request, or opens it again.
     *
     * @param rootCommentId the thread's first comment, by which the host finds the thread
     */
    public record ResolveThread(String workspaceId, String repo, int number, long rootCommentId, boolean resolved)
            implements Act {}

    /** Asks someone to review a pull request, or takes the request back. */
    public record RequestReview(String workspaceId, String repo, int number, String login, boolean requested)
            implements Act {}

    /** Posts a review's open findings to its pull request, or sends them to the task that wrote it. */
    public record Findings(String reviewId, List<String> labels, boolean fix)
            implements Act
    {
        public Findings
        {
            labels = ImmutableList.copyOf(labels);
        }
    }

    public record ResumeReview(String reviewId)
            implements Act {}

    /** Keeps a card off the phone's Home, or brings it back. */
    public record Hide(String cardId, boolean hidden)
            implements Act {}
}
