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
package io.github.shiftinglabs.shifting.app.review;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Usage;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskDefaults;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TaskWorktree;
import io.github.shiftinglabs.shifting.agent.core.TitleSource;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.core.domain.DiffFile;
import io.github.shiftinglabs.shifting.core.review.AgentReview;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidate;
import io.github.shiftinglabs.shifting.core.review.ReviewCandidateCheck;
import io.github.shiftinglabs.shifting.core.review.ReviewInvestigation;
import io.github.shiftinglabs.shifting.core.review.ReviewRun;
import io.github.shiftinglabs.shifting.core.review.ReviewStep;
import io.github.shiftinglabs.shifting.core.review.ReviewTokens;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BooleanSupplier;

import static io.github.shiftinglabs.shifting.agent.core.AgentTaskFixtures.created;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.discoveryCandidate;
import static io.github.shiftinglabs.shifting.app.review.ReviewTestData.pullRequestReview;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class TestReviewChecker
{
    private static final Instant NOW = Instant.parse("2026-01-01T00:00:00Z");
    private static final String HEAD = "a".repeat(40);
    private static final TaskId TASK_ID = TaskId.valueOf("11111111-1111-4111-8111-111111111111");
    private static final AgentReview REVIEW = pullRequestReview("review", "workspace", "owner/repo", 7, TASK_ID.toString(), NOW);
    private static final AgentTask TASK = created(TASK_ID, true, "Review owner/repo#7", TitleSource.USER, new AgentLaneId("codex"),
            new TaskWorktree(TASK_ID, "workspace", new RepositoryIdentity("owner", "repo"), Path.of("/tmp/shifting/worktrees").resolve(TASK_ID.toString()),
                    "shifting/task/" + TASK_ID, HEAD), AgentTaskDefaults.forPermission(AgentPermissionPolicy.AUTO), NOW);

    private InMemoryReviewStore store;
    private ReviewTools tools;
    private ReviewSweep sweeps;
    private final List<Set<String>> batches = new ArrayList<>();
    private final List<BooleanSupplier> actives = new ArrayList<>();

    @BeforeEach
    void setUp()
    {
        store = new InMemoryReviewStore();
        tools = mock(ReviewTools.class);
        sweeps = mock(ReviewSweep.class);
        when(sweeps.leads(anyString(), anyString())).thenReturn(ImmutableList.of());
        when(tools.checkerTools(eq("review"), eq("run"), any(), any(), any())).thenAnswer(invocation -> {
            batches.add(ImmutableSet.copyOf(invocation.<Set<String>>getArgument(3)));
            actives.add(invocation.getArgument(4));
            return ImmutableList.of();
        });
    }

    @Test
    void checksTheOldestCandidatesInBatchesAndOffersEachOnce()
    {
        store.insertRun(investigating(1, 2, 3, 4, 5, 6));
        when(sweeps.leads("review", "run")).thenReturn(ImmutableList.of(lead("First"), lead("Second")));
        // Each session settles every candidate it was given apart from 6, which it leaves without a verdict.
        ReviewChecker checker = checker((task, prompt, sessionTools, started) -> {
            batches.getLast().stream().filter(id -> !id.equals("6")).forEach(id -> record(id, ReviewCandidateCheck.Outcome.LEFT));
            return new Usage(700, 500, 40, Optional.empty());
        });

        checker.nudge(REVIEW, store.findRun("run").orElseThrow(), TASK);

        // Candidate 3 carries an earlier finding, which validation reassesses; candidate 6 is not offered twice.
        assertThat(batches).containsExactly(ImmutableSet.of("1", "2", "4", "5"), ImmutableSet.of("6", "L1", "L2"));
        assertThat(store.findRun("run").orElseThrow().checks()).extracting(ReviewCandidateCheck::candidate).containsExactlyInAnyOrder("1", "2", "4", "5", "L1", "L2");
        assertThat(store.findRun("run").orElseThrow().helperTokens()).isEqualTo(new ReviewTokens(1400, 1000, 80));
    }

    @Test
    void doesNothingOnceTheInvestigationHasSealed()
    {
        ReviewRun run = investigating(1, 2);
        ReviewStep sealed = run.currentStep().orElseThrow().withInvestigation(run.investigation().orElseThrow());
        store.insertRun(run.replaceCurrentStep(sealed, NOW).withStep(sealed.next(ReviewStep.Kind.VALIDATE), NOW));
        ReviewChecker checker = checker((task, prompt, sessionTools, started) -> Usage.NONE);

        checker.nudge(REVIEW, store.findRun("run").orElseThrow(), TASK);

        assertThat(batches).isEmpty();
    }

    @Test
    void cancellingStopsTheBatchAndStartsNoOther()
    {
        store.insertRun(investigating(1, 2, 3, 4, 5));
        List<ReviewChecker> holder = new ArrayList<>();
        holder.add(checker((task, prompt, sessionTools, started) -> {
            assertThat(actives.getLast().getAsBoolean()).isTrue();
            holder.getFirst().cancel("review");
            assertThat(actives.getLast().getAsBoolean()).isFalse();
            return Usage.NONE;
        }));

        holder.getFirst().nudge(REVIEW, store.findRun("run").orElseThrow(), TASK);

        assertThat(batches).containsExactly(ImmutableSet.of("1", "2", "4", "5"));
    }

    @Test
    void aRunningBatchHoldsBackTheNextNudge()
    {
        store.insertRun(investigating(1));
        List<ReviewChecker> holder = new ArrayList<>();
        holder.add(checker((task, prompt, sessionTools, started) -> {
            if (batches.size() == 1) {
                // The investigation records another candidate while this batch runs; its nudge waits for the batch to end.
                store.updateRun(store.findRun("run").orElseThrow().withInvestigation(draft(1, 2), NOW));
                holder.getFirst().nudge(REVIEW, store.findRun("run").orElseThrow(), TASK);
                assertThat(batches).hasSize(1);
            }
            return Usage.NONE;
        }));

        holder.getFirst().nudge(REVIEW, store.findRun("run").orElseThrow(), TASK);

        assertThat(batches).containsExactly(ImmutableSet.of("1"), ImmutableSet.of("2"));
    }

    private ReviewChecker checker(ReviewChecker.Checker session)
    {
        return new ReviewChecker(store, tools, sweeps, new ReviewHelperTokens(store, new ReviewLocks()), Runnable::run, session);
    }

    private void record(String candidate, ReviewCandidateCheck.Outcome outcome)
    {
        store.updateRun(store.findRun("run").orElseThrow().withCheck(
                new ReviewCandidateCheck(candidate, outcome, "Only a run can settle it", ImmutableList.of(), Optional.empty(), Optional.empty()), NOW));
    }

    private static ReviewLead lead(String claim)
    {
        return new ReviewLead("src/App.java", OptionalInt.of(3), ReviewLead.Lens.MECHANISMS, ReviewLead.Kind.DEFECT, claim, "Fix it.");
    }

    /** A run still in its investigation, whose draft holds the given candidates; candidate 3 reassesses a carried finding. */
    private static ReviewRun investigating(int... numbers)
    {
        return new ReviewRun("run", "review", 1, ReviewRun.Scope.FULL, "main", HEAD, HEAD, HEAD, Optional.empty(), Optional.empty(), ImmutableList.of(),
                ImmutableList.of(new DiffFile("src/App.java", "modified", 1, 0, "@@ -1 +1 @@\n-old\n+new")), ImmutableList.of(), ReviewRun.State.RUNNING, Optional.empty(),
                Optional.of(draft(numbers)), ImmutableList.of(ReviewStep.initial()), false, ImmutableMap.of(), ImmutableMap.of(), ImmutableList.of(),
                Optional.empty(), 0, NOW, NOW, Optional.empty());
    }

    private static ReviewInvestigation draft(int... numbers)
    {
        ImmutableList.Builder<ReviewCandidate> candidates = ImmutableList.builder();
        for (int number : numbers) {
            candidates.add(discoveryCandidate(number, "Hypothesis " + number, number == 3 ? Optional.of("finding-3") : Optional.empty()));
        }
        return new ReviewInvestigation("map", ImmutableList.of(), ImmutableList.of(), candidates.build(), ImmutableList.of(), ImmutableList.of(), Optional.empty(),
                ImmutableList.of(), Optional.empty());
    }
}
