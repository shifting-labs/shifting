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
package io.github.shiftinglabs.shifting.app.ci;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventEnvelope;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessageKind;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload.MessagePhase;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentEventSource;
import io.github.shiftinglabs.shifting.agent.core.AgentHistoryPage;
import io.github.shiftinglabs.shifting.agent.core.BlobRef;
import io.github.shiftinglabs.shifting.agent.core.EventId;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.app.service.ci.BoundedCiLog;
import io.github.shiftinglabs.shifting.app.service.ci.CiLogReader;
import io.github.shiftinglabs.shifting.app.service.ci.ReadCiLogQuery;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttempt.FailureEvidence;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixAttemptId;
import io.github.shiftinglabs.shifting.core.ci.CiAutofixRunId;
import io.github.shiftinglabs.shifting.core.ci.CiHeadSnapshot;
import io.github.shiftinglabs.shifting.core.ci.CiJob;
import io.github.shiftinglabs.shifting.core.ci.CiRun;
import io.github.shiftinglabs.shifting.core.ci.CiStep;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestCi;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.LongStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITLAB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TestCiAutofixLogReader
{
    private static final String HEAD_SHA = "a".repeat(40);

    @Test
    void readsTheTurnsOwnLatestAnswerNewestFirst()
    {
        AgentEventService events = mock(AgentEventService.class);
        CiAutofixLogReader reader = new CiAutofixLogReader(mock(CiLogReader.class), events);
        TaskId taskId = TaskId.random();
        TurnId turnId = TurnId.random();
        AgentEventSource child = new AgentEventSource(Optional.of("child"), Optional.of("root"), Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        // The newest page holds a subagent's answer; the task's own answer is on the older page.
        when(events.readHistory(taskId, OptionalLong.empty(), OptionalLong.empty())).thenReturn(new AgentHistoryPage(
                ImmutableList.of(answer(taskId, 3, turnId, child, "Child: tests pass")), OptionalLong.of(3), OptionalLong.empty(), 3));
        when(events.readHistory(taskId, OptionalLong.of(3), OptionalLong.empty())).thenReturn(new AgentHistoryPage(
                ImmutableList.of(answer(taskId, 1, turnId, AgentEventSource.root(), "Draft"), answer(taskId, 2, turnId, AgentEventSource.root(), "Fixed the build")),
                OptionalLong.empty(), OptionalLong.empty(), 3));

        assertThat(reader.readFinalMessage(taskId, turnId)).contains("Fixed the build");
    }

    private static AgentEventEnvelope answer(TaskId taskId, long sequence, TurnId turnId, AgentEventSource source, String text)
    {
        return new AgentEventEnvelope(AgentEventEnvelope.CURRENT_SCHEMA_VERSION, EventId.random(), sequence, taskId, Optional.of(turnId), source, Instant.EPOCH,
                new AgentEventPayload.AssistantMessage(MessageKind.ANSWER, MessagePhase.FINAL, text));
    }

    @Test
    void boundsParallelDownloadsAndKeepsOrderedEvidenceWhenOneLogIsUnavailable()
            throws Exception
    {
        CiLogReader logs = mock(CiLogReader.class);
        CiAutofixLogReader reader = new CiAutofixLogReader(logs, mock(AgentEventService.class));
        TaskId taskId = TaskId.random();
        HostingTarget target = target();
        PullRequestCi ci = mock(PullRequestCi.class);
        CiHeadSnapshot snapshot = snapshot();
        CountDownLatch entered = new CountDownLatch(4);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch laterDownloaded = new CountDownLatch(1);
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximumActive = new AtomicInteger();
        when(logs.read(any(), any(), any())).thenAnswer(invocation -> {
            assertThat(invocation.<HostingTarget>getArgument(0)).isSameAs(target);
            assertThat(invocation.<PullRequestCi>getArgument(1)).isSameAs(ci);
            ReadCiLogQuery query = invocation.getArgument(2);
            assertThat(query.taskId()).isEqualTo(taskId);
            assertThat(query.maximumBytes()).isEqualTo(1024 * 1024);
            maximumActive.accumulateAndGet(active.incrementAndGet(), Math::max);
            entered.countDown();
            try {
                assertThat(release.await(5, TimeUnit.SECONDS)).isTrue();
                if (query.job().id() == 1) {
                    assertThat(laterDownloaded.await(5, TimeUnit.SECONDS)).isTrue();
                }
                if (query.job().id() == 5) {
                    laterDownloaded.countDown();
                }
                return query.job().id() == 2 ? BoundedCiLog.unavailable("GitHub returned HTTP 404") : log(query.job().id());
            }
            finally {
                active.decrementAndGet();
            }
        });

        List<FailureEvidence> failures;
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var pending = executor.submit(() -> reader.readFailures(taskId, target, ci, snapshot));
            try {
                assertThat(entered.await(5, TimeUnit.SECONDS)).isTrue();
                assertThat(active.get()).isEqualTo(4);
            }
            finally {
                release.countDown();
            }
            failures = pending.get(10, TimeUnit.SECONDS);
        }

        assertThat(maximumActive.get()).isEqualTo(4);
        assertThat(active.get()).isZero();
        verify(logs, times(50)).read(any(), any(), any());
        assertThat(failures).extracting(FailureEvidence::jobId).containsExactlyElementsOf(LongStream.rangeClosed(1, 50).boxed().collect(toImmutableList()));
        assertThat(failures.get(1).log()).isEmpty();
        assertThat(failures.get(1).summary()).contains("Job 2 failed at Compile", "log unavailable: GitHub returned HTTP 404");
        assertThat(failures.get(2).log().orElseThrow().truncated()).isTrue();
        assertThat(failures.get(3).log().orElseThrow().truncated()).isFalse();
        assertThat(failures.get(4).log().orElseThrow().truncated()).isFalse();

        CiAutofixAttempt attempt = CiAutofixAttempt.create(CiAutofixAttemptId.random(), CiAutofixRunId.random(), 1, HEAD_SHA, failures, Instant.EPOCH);
        assertThat(new CiAutofixPromptBuilder().build(snapshot, attempt, "main", ImmutableList.of()))
                .hasSizeLessThan(2600)
                .contains("read_pull_request_ci", "read_ci_raw_log", "untrusted evidence")
                .doesNotContain("GitHub returned HTTP 404", "Job 2", "Failed jobs:", "workflow run", "also fail on");
        assertThat(new CiAutofixPromptBuilder().build(snapshot, attempt, "main", ImmutableList.of("build / Product tests")))
                .contains("These failed jobs also fail on main and are not caused by this pull request; leave them unchanged:\n- build / Product tests\n");
    }

    private static BoundedCiLog log(long jobId)
    {
        return new BoundedCiLog(Optional.of(new BlobRef(
                "blobs/job-" + jobId,
                "text/plain",
                10)), jobId == 3, ImmutableList.of("error: compilation failed"), Optional.empty(), Optional.empty(), true);
    }

    private static CiHeadSnapshot snapshot()
    {
        return snapshot(ImmutableList.of(workflow(100, 1, 30), workflow(200, 31, 52)));
    }

    private static CiHeadSnapshot snapshot(List<CiRun> runs)
    {
        return new CiHeadSnapshot(
                PullRequestRef.of("shifting", "sample", 1),
                true,
                "author",
                RepoRef.of("shifting", "sample"),
                "feature",
                HEAD_SHA,
                "main",
                "b".repeat(40),
                "https://github.com/shifting/sample/pull/1",
                runs);
    }

    /** A provider other than GitHub, so the reader cannot depend on one. */
    private static HostingTarget target()
    {
        HostingInstance instance = new HostingInstance(1, GITLAB, URI.create("https://gitlab.example.com"), URI.create("https://gitlab.example.com/api/v4"));
        URI url = URI.create("https://gitlab.example.com/shifting/sample");
        return new HostingTarget(new HostingAccess(instance, "token"), new HostingRepository(2, instance.id(), "42", "shifting/sample", url, url, Optional.empty(),
                Optional.of("main")));
    }

    private static CiRun workflow(long workflowId, long firstJob, long lastJob)
    {
        ImmutableList.Builder<CiJob> jobs = ImmutableList.builder();
        jobs.add(new CiJob(workflowId, workflowId, "Passing job", 1, "completed", Optional.of("success"), "https://github.com/actions/jobs/" + workflowId, ImmutableList.of()));
        for (long jobId = firstJob; jobId <= lastJob; jobId++) {
            jobs.add(new CiJob(
                    jobId,
                    workflowId,
                    "Job " + jobId,
                    1,
                    "completed",
                    Optional.of("failure"),
                    "https://github.com/actions/jobs/" + jobId,
                    ImmutableList.of(new CiStep(1, "Compile", "completed", Optional.of("failure")))));
        }
        return new CiRun(workflowId, workflowId, "Build", 1, "completed", Optional.of("failure"), HEAD_SHA, "https://github.com/actions/runs/" + workflowId, jobs.build());
    }

    @Test
    void readsAFailureThatTwoTriggersOfOneWorkflowShareOnce()
    {
        CiLogReader logs = mock(CiLogReader.class);
        when(logs.read(any(), any(), any())).thenReturn(errorLog(ImmutableList.of("error: cannot find symbol")));
        CiAutofixLogReader reader = new CiAutofixLogReader(logs, mock(AgentEventService.class));
        // The same workflow ran once for push and once for pull_request, and both failed the same way.
        CiRun push = new CiRun(900, 80, "Build", 1, "completed", Optional.of("failure"), HEAD_SHA, "https://github.com/actions/runs/900", ImmutableList.of(compileJob(902, 900)));
        CiRun pullRequest = new CiRun(910, 80, "Build", 1, "completed", Optional.of("failure"), HEAD_SHA, "https://github.com/actions/runs/910",
                ImmutableList.of(compileJob(912, 910)));

        List<FailureEvidence> failures = reader.readFailures(TaskId.random(), target(), mock(PullRequestCi.class), snapshot(ImmutableList.of(push, pullRequest)));

        assertThat(failures).extracting(FailureEvidence::jobId).containsExactly(902L);
        assertThat(CiAutofixAttempt.create(CiAutofixAttemptId.random(), CiAutofixRunId.random(), 1, HEAD_SHA, failures, Instant.EPOCH).failures()).hasSize(1);
    }

    private static CiJob compileJob(long jobId, long runId)
    {
        return new CiJob(jobId, runId, "Compile", 1, "completed", Optional.of("failure"), "https://github.com/actions/jobs/" + jobId,
                ImmutableList.of(new CiStep(3, "Compile Java", "completed", Optional.of("failure"))));
    }

    @Test
    void computesStableBoundedSignatureFromProgramFacts()
    {
        CiJob job = failedJob();
        CiRun workflow = failedWorkflow(job);
        BoundedCiLog firstLog = errorLog(ImmutableList.of("error: cannot find symbol", "build failed"));
        BoundedCiLog sameLog = errorLog(ImmutableList.of("error: cannot find symbol", "build failed"));

        String first = CiAutofixLogReader.failureSignature(workflow, job, firstLog);
        String second = CiAutofixLogReader.failureSignature(workflow, job, sameLog);
        String changed = CiAutofixLogReader.failureSignature(workflow, job, errorLog(ImmutableList.of("error: incompatible types", "build failed")));

        assertThat(first).isEqualTo(second);
        assertThat(first).isEqualTo("ci-d92f27942a14baa8c53c3021492e7eb7ab62d7ed5d69d24e7d0671fe99a0a06b");
        assertThat(changed).isNotEqualTo(first);
        assertThat(CiAutofixLogReader.failureSignature(workflow, job, errorLog(ImmutableList.of("错误: café 😀"))))
                .isEqualTo("ci-b23706f0dba15d1f83dab5c3f8978948bb92e07ef60a99afe00c3f87cde14a46");
    }

    private static CiRun failedWorkflow(CiJob job)
    {
        return new CiRun(900, 80, "Build", 2, "completed", Optional.of("failure"), HEAD_SHA, "https://github.com/actions/runs/900", ImmutableList.of(job));
    }

    private static CiJob failedJob()
    {
        return new CiJob(
                902,
                900,
                "Compile",
                2,
                "completed",
                Optional.of("failure"),
                "https://github.com/actions/jobs/902",
                ImmutableList.of(new CiStep(3, "Compile Java", "completed", Optional.of("failure"))));
    }

    private static BoundedCiLog errorLog(List<String> errors)
    {
        return new BoundedCiLog(Optional.of(new BlobRef("blobs/log", "text/plain", 10)), false, errors, Optional.empty(), Optional.empty(), true);
    }
}
