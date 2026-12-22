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
package io.github.shiftinglabs.shifting.app.notices;

import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.service.recent.PrMovement;
import io.github.shiftinglabs.shifting.app.workspace.TaskPullRequestOwnership;
import io.github.shiftinglabs.shifting.core.domain.PrActivitySummary;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PullRequest;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.PullRequestStore;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Comparator.comparing;
import static java.util.Comparator.naturalOrder;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/**
 * Where a task's pull request stands and what happened on it, from stored rows alone, so a card that waits on the user can tell that its
 * pull request moved since it was asked.
 */
@Component
public class PullFacts
{
    /** What the facts are read from. */
    public static final List<String> TABLES = ImmutableList.of("pull_requests", "pr_timeline", "pull_request_task");
    private static final Set<String> SAID = ImmutableSet.of("commented", "reviewed", "review_commented");
    private static final int SUMMARIZED = 3;
    private static final Splitter PARTS = Splitter.on('|');
    private static final int HEAD = 1;
    private static final int CONFLICT = 2;
    private static final int CHECKS = 3;
    private static final String CLEAN = "clean";
    private static final String PASSING = "passing";

    private final TaskPullRequestOwnership ownership;
    private final PullRequestStore pullRequests;
    private final PrDetailStore details;
    private final WriteVersion writes;
    // Read on every poll for each waiting card, so each task's is kept until one of the tables is written.
    private final Map<TaskId, Held> held = new ConcurrentHashMap<>();

    public PullFacts(TaskPullRequestOwnership ownership, PullRequestStore pullRequests, PrDetailStore details, WriteVersion writes)
    {
        this.ownership = requireNonNull(ownership, "ownership is null");
        this.pullRequests = requireNonNull(pullRequests, "pullRequests is null");
        this.details = requireNonNull(details, "details is null");
        this.writes = requireNonNull(writes, "writes is null");
    }

    /**
     * @param facts what can settle a question: its state, newest commit, conflict, finished checks, reviewers, decision and newest words.
     *         Labels and running checks settle nothing and change often, so they are left out.
     */
    public record Standing(PullRequest pull, String facts)
    {
        public Standing
        {
            requireNonNull(pull, "pull is null");
            requireNonNull(facts, "facts is null");
        }
    }

    private record Held(String version, Optional<Standing> standing) {}

    /** One thing that happened, such as "you requested a review from sam", and the words that came with it. */
    public record Change(Instant at, String text, Optional<String> words) {}

    /** The task's own pull request as last synced; empty while it has none. */
    public Optional<Standing> standing(AgentTask task)
    {
        // The version is read before the rows, so a write landing in between makes the next call read them again.
        String version = writes.current(TABLES);
        Held known = held.get(task.id());
        if (known == null || !known.version().equals(version)) {
            known = new Held(version, ownership.linkedPullRequest(task).map(pull -> new Standing(pull, facts(pull))));
            held.put(task.id(), known);
        }
        return known.standing();
    }

    private String facts(PullRequest pull)
    {
        if (pull.mergedAt() != null || pull.closedAt() != null) {
            return pull.mergedAt() != null ? "merged" : "closed";
        }
        String conflict = pull.mergeable() == null ? "" : pull.mergeable() ? CLEAN : "conflict";
        String checks = pull.ciStatus() == null ? "" : switch (pull.ciStatus()) {
            case PASSING -> PASSING;
            case FAILING -> "failing";
            case PENDING, NONE -> "";
        };
        return String.join("|", pull.draft() ? "draft" : "open", Optional.ofNullable(pull.headPushedAt()).map(Instant::toString).orElse(""), conflict, checks,
                pull.requestedReviewers().stream().sorted().collect(joining(",")), Optional.ofNullable(pull.reviewDecision()).orElse(""),
                newestWords(pull).map(Instant::toString).orElse(""));
    }

    /**
     * Whether what was asked on {@code before} at {@code since} may no longer hold. A pull request whose merge or checks are still being
     * worked out says nothing yet, a good answer after that was to be expected, and a commit made before the question is the asking turn's.
     */
    public static boolean moved(Optional<String> before, Optional<String> now, Instant since)
    {
        if (now.isEmpty() || before.isEmpty()) {
            return now.isPresent();
        }
        List<String> old = PARTS.splitToList(before.orElseThrow());
        List<String> current = PARTS.splitToList(now.orElseThrow());
        if (old.size() != current.size()) {
            return true;
        }
        for (int part = 0; part < current.size(); part++) {
            String value = current.get(part);
            if (value.equals(old.get(part))) {
                continue;
            }
            boolean expected = switch (part) {
                case HEAD -> value.isEmpty() || !Instant.parse(value).isAfter(since);
                case CONFLICT, CHECKS -> value.isEmpty() || old.get(part).isEmpty() && (value.equals(CLEAN) || value.equals(PASSING));
                default -> false;
            };
            if (!expected) {
                return true;
            }
        }
        return false;
    }

    /** Whether the checks finished and passed since the question was asked on {@code before}. */
    static boolean nowPassing(String before, String now)
    {
        List<String> old = PARTS.splitToList(before);
        List<String> current = PARTS.splitToList(now);
        return old.size() > CHECKS && current.size() > CHECKS && !old.get(CHECKS).equals(PASSING) && current.get(CHECKS).equals(PASSING);
    }

    /** The commit the pull request was last seen at; empty until its page was read. */
    Optional<String> head(PullRequest pull)
    {
        return details.find(pull.id()).map(detail -> detail.raw().headSha());
    }

    /** When a person last commented or reviewed: the card's summary can know it before the timeline is read again. */
    private Optional<Instant> newestWords(PullRequest pull)
    {
        Stream<Instant> summary = Optional.ofNullable(pullRequests.findActivities(ImmutableSet.of(pull.id())).get(pull.id())).stream()
                .filter(activity -> SAID.contains(activity.event()) && activity.actor().filter(PrMovement::bot).isEmpty()).map(PrActivitySummary::timestamp);
        return Stream.concat(summary, timeline(pull).stream().flatMap(event -> event.event().equals("review_thread")
                        ? event.payload().comments().stream().filter(comment -> !comment.actorBot() && !PrMovement.bot(comment.actor())).map(comment -> comment.timestamp())
                        : Stream.of(event).filter(said -> SAID.contains(said.event()) && !bot(said)).map(PrTimelineEvent::timestamp)))
                .filter(at -> at != null).max(naturalOrder());
    }

    private List<PrTimelineEvent> timeline(PullRequest pull)
    {
        return details.find(pull.id()).map(StoredPrDetail::timeline).orElse(ImmutableList.of());
    }

    /** What people did on the pull request after {@code since}, oldest first. The user's own steps say "you". */
    public List<Change> changes(PullRequest pull, Instant since)
    {
        List<Change> changes = new ArrayList<>();
        for (PrTimelineEvent event : timeline(pull)) {
            if (event.event().equals("review_thread")) {
                event.payload().comments().stream().filter(comment -> !comment.actorBot() && !PrMovement.bot(comment.actor())).forEach(comment ->
                        add(changes, comment.timestamp(), since, who(pull, comment.actor()) + " commented on the code", comment.body()));
            }
            else if (!bot(event)) {
                did(event).ifPresent(did -> add(changes, event.timestamp(), since, event.event().equals("committed") ? did : who(pull, event.actor()) + " " + did,
                        SAID.contains(event.event()) ? event.body() : null));
            }
        }
        return changes.stream().sorted(comparing(Change::at)).collect(toImmutableList());
    }

    private static void add(List<Change> changes, Instant at, Instant since, String text, String words)
    {
        if (at != null && at.isAfter(since)) {
            changes.add(new Change(at, text, Optional.ofNullable(words).filter(said -> !said.isBlank())));
        }
    }

    private static Optional<String> did(PrTimelineEvent event)
    {
        String reviewer = Optional.ofNullable(event.payload().requestedReviewer()).orElse("a team");
        return Optional.ofNullable(switch (event.event()) {
            case "review_requested" -> "requested a review from " + reviewer;
            case "review_request_removed" -> "took back the review request for " + reviewer;
            case "commented" -> "commented";
            case "reviewed" -> "APPROVED".equalsIgnoreCase(event.payload().state()) ? "approved it"
                    : "CHANGES_REQUESTED".equalsIgnoreCase(event.payload().state()) ? "asked for changes" : "reviewed it";
            case "committed" -> "new commits were pushed";
            case "head_ref_force_pushed" -> "pushed the branch again";
            case "ready_for_review" -> "marked it ready for review";
            case "convert_to_draft" -> "turned it back into a draft";
            case "merged" -> "merged it";
            case "closed" -> "closed it";
            case "reopened" -> "reopened it";
            default -> null;
        });
    }

    /**
     * What moved since a question was asked on {@code before} at {@code since}, in one line, such as "you requested reviews from alex and
     * sam". The stored timeline can lag behind the facts, so it can only say that the pull request changed.
     */
    public String summary(Standing now, Optional<String> before, Instant since)
    {
        String asked = " requested a review from ";
        Map<String, List<String>> parts = new LinkedHashMap<>();
        for (Change change : changes(now.pull(), since)) {
            int split = change.text().indexOf(asked);
            List<String> reviewers = parts.computeIfAbsent(split < 0 ? change.text() : change.text().substring(0, split), _ -> new ArrayList<>());
            if (split >= 0) {
                reviewers.add(change.text().substring(split + asked.length()));
            }
        }
        // The timeline has no line for a conflict or for checks.
        List<String> old = before.map(PARTS::splitToList).orElse(ImmutableList.of());
        List<String> current = PARTS.splitToList(now.facts());
        if (old.size() == current.size() && old.size() > CHECKS) {
            if (!old.get(CONFLICT).equals(current.get(CONFLICT)) && !current.get(CONFLICT).isEmpty() && !(old.get(CONFLICT).isEmpty() && current.get(CONFLICT).equals(CLEAN))) {
                parts.put(current.get(CONFLICT).equals(CLEAN) ? "the conflicts are gone" : "the branch now has conflicts", ImmutableList.of());
            }
            if (!old.get(CHECKS).equals(current.get(CHECKS)) && !current.get(CHECKS).isEmpty()) {
                parts.put(current.get(CHECKS).equals(PASSING) ? "the checks pass now" : "the checks fail now", ImmutableList.of());
            }
        }
        if (parts.isEmpty()) {
            return "the pull request changed";
        }
        return and(Stream.concat(parts.entrySet().stream().limit(SUMMARIZED).map(part -> switch (part.getValue().size()) {
            case 0 -> part.getKey();
            case 1 -> part.getKey() + asked + part.getValue().getFirst();
            default -> part.getKey() + " requested reviews from " + and(part.getValue().stream().distinct().collect(toImmutableList()));
        }), parts.size() > SUMMARIZED ? Stream.of("more happened") : Stream.empty()).collect(toImmutableList()));
    }

    private static String and(List<String> items)
    {
        return items.size() == 1 ? items.getFirst() : String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.getLast();
    }

    private static String who(PullRequest pull, String actor)
    {
        String name = Optional.ofNullable(actor).orElse("someone");
        return pull.origin() == PullRequest.Origin.AUTHORED && name.equalsIgnoreCase(pull.author()) ? "you" : name;
    }

    private static boolean bot(PrTimelineEvent event)
    {
        return event.payload().actorBot() || PrMovement.bot(event.actor());
    }
}
