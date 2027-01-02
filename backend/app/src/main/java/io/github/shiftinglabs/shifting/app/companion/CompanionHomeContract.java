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
package io.github.shiftinglabs.shifting.app.companion;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.companion.CompanionRequestContract.InWorkspace;
import io.github.shiftinglabs.shifting.core.domain.AgendaDay;
import lombok.AccessLevel;
import lombok.Builder;
import lombok.With;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.app.companion.CompanionReadBounds.text;
import static java.util.Objects.requireNonNull;

/**
 * The phone's Assistant Home: what needs the user, what runs, what got done and what to start, as the Mac stores them. Each option carries
 * the step the Mac takes on the phone user's tap; that step never leaves the Mac.
 */
public final class CompanionHomeContract
{
    private CompanionHomeContract() {}

    /**
     * @param cards the Decide queue; the phone orders it
     * @param picks today's open picks in the Mac's order, the current one first
     * @param done today's picks finished
     * @param tomorrow today's picks set aside for tomorrow, Less like this included
     * @param yourDay the day's recap once nothing is left open
     * @param rows tasks at work, the longest running first
     * @param work today's handled picks, newest first
     * @param decisions the decisions of the last 24 hours, on this Mac and its phones, newest first
     */
    public record Home(int version, long generatedAt, String day, List<Card> cards, List<Pick> picks, int done, int tomorrow, Optional<YourDay> yourDay,
            List<Row> rows, List<Handled> work, List<Decided> decisions)
    {
        public Home
        {
            cards = ImmutableList.copyOf(cards);
            picks = ImmutableList.copyOf(picks);
            rows = ImmutableList.copyOf(rows);
            work = ImmutableList.copyOf(work);
            decisions = ImmutableList.copyOf(decisions);
        }
    }

    /**
     * One card of the Decide queue: a decision or ask that needs the user, a result to decide, a next step, or news. It keeps no more than
     * the phone shows of each.
     *
     * @param kind question, approval, mention, reply, failed, stuck, review, outdated, draft, delivered or fyi for an agent's card; question,
     *     too, for a planned step of a pull request that waits for the user's click; close for
     *     work whose linked pull requests and tasks are done and whose close rule asks first; for an
     *     item of the Mac's waiting queue reviewRequest, reviewAgain, mention, reply, changesRequested, checkFailed, markReady, readyToMerge,
     *     yourPull, assigned or fyi; a phone leaves out a card whose kind it doesn't know
     * @param links the other items the card's subject is linked to, its own subject left out
     * @param since when it became the user's, which line 1 counts from; empty when that moment is not known, as no wait beats a wrong one
     * @param options the recommended one first
     * @param dismiss Dismiss, Got it or Mark read, with what it does on the Mac; none on the user's own pull request, which only Later sets
     *     aside
     * @param asked who asks, as the context's Asked by row says it
     * @param draft a drafted reply that its option posts
     * @param review the agent review a review card's findings come from
     * @param thread the Assistant conversation the card's asks go to, once it has one
     * @param pull the size of the pull request the card is about, when the Mac has stored it
     * @param group people or work for an item of the waiting queue, as the Mac's Decide orders it; none for an agent's card
     * @param size S, M, L or XL for an item of the waiting queue, as its pick would say it
     * @param by the login the verdict names, whose face goes before it
     * @param later when an item of the waiting queue can come back, then Not interested, as the Mac's Later offers them
     * @param parts what the card's Context opens to, in order
     * @param answer a question card's answer in the phone user's own words, which the phone offers as a text field; never sent
     */
    @Builder(builderMethodName = "", toBuilder = true, access = AccessLevel.PACKAGE)
    public record Card(String id, String kind, Subject subject, List<Subject> links, @JsonProperty("taskID") Optional<String> taskId, Optional<Long> deadline,
            Optional<Long> since, String verdict, Optional<String> command, List<Fact> facts, List<Option> options, Optional<Option> dismiss, List<String> context,
            Optional<String> asked, Optional<String> draft, @JsonProperty("reviewID") Optional<String> review, List<Finding> findings, Optional<String> thread,
            Optional<PullFacts> pull, Optional<String> group, Optional<String> size, Optional<String> by, List<Later> later, List<Part> parts,
            @JsonIgnore Optional<Option> answer)
    {
        static final int OPTIONS = 3;
        static final int CONTEXT = 6;
        static final int VERDICT = 400;
        static final int COMMAND = 4096;
        private static final int FACTS = 3;

        public Card
        {
            links = ImmutableList.copyOf(links);
            verdict = text(verdict, VERDICT);
            command = command.map(line -> text(line, COMMAND));
            facts = facts.stream().limit(FACTS).collect(toImmutableList());
            options = options.stream().limit(OPTIONS).collect(toImmutableList());
            requireNonNull(dismiss, "dismiss is null");
            context = context.stream().filter(line -> !line.isBlank()).limit(CONTEXT).map(line -> text(line, 1000)).collect(toImmutableList());
            draft = draft.map(words -> text(words, 4000));
            findings = ImmutableList.copyOf(findings);
            requireNonNull(group, "group is null");
            requireNonNull(size, "size is null");
            requireNonNull(by, "by is null");
            later = ImmutableList.copyOf(later);
            parts = ImmutableList.copyOf(parts);
            requireNonNull(answer, "answer is null");
        }

        /** A card with nothing yet but what it is about and its words; the builder names whatever else it shows. */
        static CardBuilder saying(String id, String kind, Subject subject, String verdict)
        {
            return new Card(id, kind, subject, ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty(), verdict, Optional.empty(), ImmutableList.of(),
                    ImmutableList.of(), Optional.empty(), ImmutableList.of(), Optional.empty(), Optional.empty(), Optional.empty(), ImmutableList.of(), Optional.empty(),
                    Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), ImmutableList.of(), ImmutableList.of(), Optional.empty()).toBuilder();
        }
    }

    /**
     * One way Later sets an item of the waiting queue aside, or Not interested.
     *
     * @param hint when it comes back, such as "when new commits are pushed"
     * @param act what the Mac does on the tap; never sent
     */
    public record Later(String id, String label, String hint, String done, @JsonIgnore Act act)
    {
        public Later
        {
            requireNonNull(act, "act is null");
        }

        Option option()
        {
            return Option.of(id, label, done, act);
        }
    }

    /**
     * One part of a card's Context.
     *
     * @param kind summary (what the read made of it), row (a label, the people it names, then its words), quote (someone's words, by
     *     {@code people}, at {@code place}), commit (a short revision as {@code label} and its message) or check (a failing check's name)
     * @param people the logins whose faces and names the part shows
     * @param place where the quoted words are, such as "commit.py:212"
     */
    public record Part(String kind, Optional<String> label, String text, List<String> people, Optional<String> place)
    {
        public Part
        {
            requireNonNull(label, "label is null");
            requireNonNull(text, "text is null");
            people = ImmutableList.copyOf(people);
            requireNonNull(place, "place is null");
        }
    }

    /**
     * @param kind pullRequest, issue, task, jira or note (a local work item)
     * @param state open, draft, merged or closed for a pull request; open or closed for an issue; running, waiting, failed or done for a task;
     *     the status category for a Jira ticket; the work item's state for a note
     * @param ref "owner/repo#41", a Jira key, or the task's or note's title
     * @param title the pull request's, issue's or ticket's title; a task's or a note's ref already is its title
     * @param author who opened the pull request or issue
     * @param ticket the Jira ticket, for its sheet
     * @param url the page of a pull request or issue that no watched repository here has, which the phone opens in the browser; a watched
     *     one opens in its app
     */
    public record Subject(String kind, String state, String ref, Optional<String> title, Optional<String> author, @JsonProperty("workspaceID") Optional<String> workspaceId,
            Optional<Integer> number, @JsonProperty("taskID") Optional<String> taskId, @JsonProperty("workItemID") Optional<String> workItemId, Optional<Ticket> ticket,
            Optional<String> url)
    {
        public Subject(String kind, String state, String ref, Optional<String> title, Optional<String> author, Optional<String> workspaceId, Optional<Integer> number,
                Optional<String> taskId, Optional<String> workItemId, Optional<Ticket> ticket)
        {
            this(kind, state, ref, title, author, workspaceId, number, taskId, workItemId, ticket, Optional.empty());
        }
    }

    public record Ticket(@JsonProperty("cloudID") String cloudId, @JsonProperty("issueID") String issueId) {}

    /**
     * A pull request's size, as the detail the Mac has stored gives it.
     *
     * @param commits how many commits it has; empty when the stored detail has no count
     * @param files how many files it changes; empty when its host gave no exact count
     */
    public record PullFacts(Optional<Integer> commits, Optional<Integer> files, int additions, int deletions) {}

    /**
     * @param icon a Lucide icon name
     * @param tone risk, warn, neutral or ok
     */
    public record Fact(String icon, String text, String tone, boolean mono) {}

    /**
     * @param done the past tense the phone folds the card into, such as "Allowed once"
     * @param opens the phone opens the subject itself and sends nothing; on a pick's Merge, the phone merges it itself
     * @param act what the Mac does on the tap; never sent
     */
    public record Option(String id, String label, String done, @With(AccessLevel.PACKAGE) Optional<Confirm> confirm, boolean opens, @JsonIgnore Optional<Act> act)
    {
        public Option
        {
            requireNonNull(act, "act is null");
        }

        /** An option the Mac takes on the tap. */
        static Option of(String id, String label, String done, Act act)
        {
            return new Option(id, label, done, Optional.empty(), false, Optional.of(act));
        }

        /** An option the phone takes itself. */
        static Option onPhone(String id, String label, String done)
        {
            return new Option(id, label, done, Optional.empty(), true, Optional.empty());
        }

        /** Keeps the card off the phone's Home. */
        static Option dismiss(String cardId)
        {
            return of("dismiss", "Dismiss", "Dismissed", new Hide(cardId, true));
        }
    }

    public record Confirm(String question, String button) {}

    /**
     * One finding of a review card.
     *
     * @param label the finding's short name, such as "F-1"
     * @param place where it is, such as "commit.py:212"; empty for the whole change
     * @param anchor where exactly, which View in Changes opens; empty for the whole change
     * @param suggestion the code the finding suggests, when its text carries one
     * @param resolved resolved on the Mac
     * @param postable on a line and not yet posted, so it starts in the user's review
     * @param messages the user's questions about it and the reviewer's answers, oldest first
     * @param replying the reviewer is answering
     */
    public record Finding(String id, String label, Optional<String> severity, String title, String body, Optional<String> place, Optional<Anchor> anchor,
            Optional<String> suggestion, int revision, long version, boolean resolved, boolean postable, List<Message> messages, boolean replying)
    {
        public Finding
        {
            messages = ImmutableList.copyOf(messages);
        }
    }

    /**
     * A finding's first line of code.
     *
     * @param path the whole path, never cut, since another file may share its name
     * @param side LEFT when the line counts in the old file, RIGHT in the new one
     * @param head the version the finding was last checked against; in another, its lines may have moved
     */
    public record Anchor(String path, String side, int line, String head) {}

    /**
     * @param mine the user's own words; else the answer
     */
    public record Message(boolean mine, String text, long at) {}

    /**
     * One of today's picks.
     *
     * @param reason asked, unfinished, focus or explore
     * @param upNext suggested when the pick it follows finished
     * @param size S, M, L or XL
     * @param since when it became the user's, which its wait counts from
     * @param primary the step its button takes; Tomorrow is always offered
     * @param less whether Less like this is offered, which every pick is; on a pull request someone waits on, it marks it Not interested
     * @param thread the Assistant conversation the pick's asks go to, once it has one
     */
    public record Pick(String id, String reason, boolean upNext, Subject subject, List<Subject> links, Optional<String> size, Optional<Long> since, String title,
            String why, Option primary, boolean less, @With(AccessLevel.PACKAGE) Optional<String> thread)
    {
        public Pick
        {
            links = ImmutableList.copyOf(links);
        }
    }

    /**
     * A task at work.
     *
     * @param step what it does now
     * @param stuck set when it looks stuck and no card says so
     * @param links the pull request it works on, and the items it was started from
     */
    public record Row(String id, @JsonProperty("taskID") String taskId, @JsonProperty("workspaceID") String workspaceId, String title, Optional<String> step, long startedAt,
            Optional<Stuck> stuck, List<Subject> links)
    {
        public Row
        {
            links = ImmutableList.copyOf(links);
        }
    }

    public record Stuck(long since, Optional<Option> action) {}

    /**
     * The day's recap, once nothing is left open.
     *
     * @param verdict how the day went in one line
     * @param finished what finished, the hardest first
     * @param open the picks set aside for tomorrow
     * @param worth the user's answer to "Worth it?"
     */
    public record YourDay(String id, String day, String verdict, List<DayLine> finished, List<DayLine> open, Optional<Boolean> worth)
    {
        public YourDay
        {
            finished = ImmutableList.copyOf(finished);
            open = ImmutableList.copyOf(open);
        }
    }

    /**
     * @param kind shipped, unblocked, learned, closed or tomorrow
     * @param key the item's short key, such as "owner/repo#36"
     */
    public record DayLine(String kind, String text, Optional<String> key) {}

    /**
     * A pick handled today.
     *
     * @param kind done, tomorrow or less
     * @param outcome what closed it, such as "Merged"
     * @param where where the user handled it on Home: mac or phone; empty when nothing on Home did
     */
    public record Handled(String id, String kind, String outcome, Subject subject, String title, Optional<Long> at, Optional<String> where) {}

    /**
     * A decision made on Home in the last 24 hours.
     *
     * @param card the card's key on the device that decided
     * @param option the option chosen, when a phone chose it
     * @param tone success, danger, neutral or info, as the outcome's tile colours it
     * @param key the item's short key
     * @param options the card's options, the recommended one first
     * @param chosen which of them was chosen
     * @param where mac or phone
     * @param failed why it did not happen, when it failed
     */
    public record Decided(String id, String card, String outcome, Optional<String> option, String tone, String verdict, String key, List<String> options,
            Optional<Integer> chosen, String where, long at, Optional<String> failed)
    {
        public Decided
        {
            options = ImmutableList.copyOf(options);
        }
    }

    /** What an option does on the Mac. */
    public sealed interface Act
            permits Decide, Words, StopTurn, Restart, Held, Mark, GotIt, Hold, Start, Fix, Review, Pull, ResolveThread, ReplyInThread, RequestReview, Findings,
            ResumeReview, Hide, Rate, Ask, AskFinding, ResolveFinding, CloseWork, AnswerStep {}

    /** Closes a work item's issue or ticket now ({@code close}), or answers Not now, as the work item's own buttons do. */
    public record CloseWork(String workspaceId, String workItemId, boolean close)
            implements Act, InWorkspace {}

    /** Does a planned step that waited for the user's click now ({@code send}), or leaves it out, as the buttons of its card on the Mac do. */
    public record AnswerStep(String workspaceId, String stepId, long revision, boolean send)
            implements Act, InWorkspace {}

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
            implements Act, InWorkspace {}

    public record StopTurn(String taskId, String turnId)
            implements Act {}

    /**
     * Stops a stuck turn, then goes on with the task once it has stopped.
     *
     * @param words Shifting's own follow-up, which says why it restarted
     */
    public record Restart(String taskId, String turnId, String words)
            implements Act {}

    /** Posts the replies Auto-Review fix holds, or keeps them back. */
    public record Held(String workspaceId, String taskId, boolean post)
            implements Act, InWorkspace {}

    /** Marks picks; an empty mark lets stored facts decide again. */
    public record Mark(List<String> refs, Optional<AgendaDay.Mark> mark)
            implements Act
    {
        public Mark
        {
            refs = ImmutableList.copyOf(refs);
        }
    }

    /** Clears a pick with Got it, as the Mac's own does, or takes that back. */
    public record GotIt(String ref, boolean seen)
            implements Act {}

    /**
     * Sets an item of the waiting queue aside, as the Mac's Later does.
     *
     * @param until tomorrow, push, checks or time
     * @param time when it comes back, for time
     */
    public record Hold(String ref, String until, Optional<Instant> time)
            implements Act {}

    /**
     * Starts the task an item suggests.
     *
     * @param pick a pick whose own step is Start, which starts at most one task a day
     */
    public record Start(String ref, boolean pick)
            implements Act {}

    /** Has the development task of the user's own pull request make the fix it waits on, as the Mac's own Fix does. */
    public record Fix(String ref)
            implements Act {}

    /** Starts the agent review of a pull request, or runs the open one on what was pushed since. */
    public record Review(String workspaceId, String repo, int number)
            implements Act, InWorkspace {}

    /**
     * A write on the pull request, as its page's own control makes it.
     *
     * @param write markReady, markDraft, rerun, mergeBase, rebase or comment
     * @param text a comment's words; the phone user's edit replaces them
     */
    public record Pull(String write, String workspaceId, String repo, int number, Optional<String> text)
            implements Act, InWorkspace {}

    /**
     * Resolves a review thread on a pull request, or opens it again.
     *
     * @param rootCommentId the thread's first comment, by which the host finds the thread
     */
    public record ResolveThread(String workspaceId, String repo, int number, long rootCommentId, boolean resolved)
            implements Act, InWorkspace {}

    /**
     * Posts a reply in a review thread on a pull request, where the words it answers were.
     *
     * @param rootCommentId the thread's first comment, by which the host finds the thread
     * @param text the reply's words; the phone user's edit replaces them
     */
    public record ReplyInThread(String workspaceId, String repo, int number, long rootCommentId, Optional<String> text)
            implements Act, InWorkspace {}

    /** Asks someone to review a pull request, or takes the request back. */
    public record RequestReview(String workspaceId, String repo, int number, String login, boolean requested)
            implements Act, InWorkspace {}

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

    /** Answers the day's "Worth it?"; empty clears the answer. */
    public record Rate(Optional<Boolean> worth)
            implements Act {}

    /**
     * Sends the phone user's question to the card's own Assistant conversation, begun now when it has none, with the card as what is on
     * screen.
     *
     * @param thread the key the card's conversation is kept under, as the Mac's own Home names the card
     */
    public record Ask(String thread, List<String> visible, Optional<String> onScreen)
            implements Act
    {
        public Ask
        {
            visible = ImmutableList.copyOf(visible);
        }
    }

    /** Asks the review's agent about one finding, in the phone user's words. */
    public record AskFinding(String reviewId, String findingId, int revision)
            implements Act {}

    /** Resolves one of a review's findings on the Mac, or opens it again. */
    public record ResolveFinding(String reviewId, String findingId, long version, boolean resolved)
            implements Act {}
}
