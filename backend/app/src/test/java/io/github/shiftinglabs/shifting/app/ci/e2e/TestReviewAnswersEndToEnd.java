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
package io.github.shiftinglabs.shifting.app.ci.e2e;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.AgentEventService;
import io.github.shiftinglabs.shifting.agent.core.AgentResourceService;
import io.github.shiftinglabs.shifting.agent.core.AgentTask;
import io.github.shiftinglabs.shifting.agent.core.AgentTaskService;
import io.github.shiftinglabs.shifting.agent.core.AgentTurnService;
import io.github.shiftinglabs.shifting.agent.core.AutomationLevel;
import io.github.shiftinglabs.shifting.agent.core.store.AgentTurnStore;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ReviewDecision;
import io.github.shiftinglabs.shifting.agent.spi.ReviewThreadReply;
import io.github.shiftinglabs.shifting.agent.spi.TestRun;
import io.github.shiftinglabs.shifting.app.agent.DevelopmentFollowupCoordinator;
import io.github.shiftinglabs.shifting.app.agent.PullRequestTaskService;
import io.github.shiftinglabs.shifting.app.agent.TaskPublicationService;
import io.github.shiftinglabs.shifting.app.agent.runtime.TaskInput;
import io.github.shiftinglabs.shifting.app.answers.AnswersView;
import io.github.shiftinglabs.shifting.app.answers.ReviewAnswers;
import io.github.shiftinglabs.shifting.app.ci.CiAutofixService;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestReadClient;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubPullRequestWriteClient;
import io.github.shiftinglabs.shifting.app.review.CommentWordsService;
import io.github.shiftinglabs.shifting.app.rules.RuleObserver;
import io.github.shiftinglabs.shifting.app.scheduler.WorkflowMonitorJob;
import io.github.shiftinglabs.shifting.app.service.github.GhCliService;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingConnectionService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRefreshService;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import io.github.shiftinglabs.shifting.app.service.rules.RuleAsk;
import io.github.shiftinglabs.shifting.app.service.rules.RuleTally;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelSetting;
import io.github.shiftinglabs.shifting.app.service.settings.AgentModelType;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.utils.BackgroundWorker;
import io.github.shiftinglabs.shifting.app.web.agent.AgentController;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceHostingService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceMetadataService;
import io.github.shiftinglabs.shifting.app.workspace.WorkspacePaths;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineComment;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.PullRequestDetail;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.hosting.RepositoryVisibility;
import io.github.shiftinglabs.shifting.core.store.HostingCredentialStore;
import io.github.shiftinglabs.shifting.core.store.HostingIdentityStore;
import io.github.shiftinglabs.shifting.core.store.PrDetailStore;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.PullRequestEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.HostingRepositoryJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.PullRequestJpaRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;

import static com.google.common.collect.MoreCollectors.onlyElement;
import static io.github.shiftinglabs.shifting.agent.core.SentWords.typed;
import static java.util.Objects.requireNonNull;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Answers to reviewers, and a fix of what keeps the pull request from merging, in the wired application up to the user's click: the rules, a
 * real checkout and push, and the saved rows, with a scripted agent and a host that only keeps what reaches it.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = "shifting.agent.desktop-session-token=" + TestReviewAnswersEndToEnd.SESSION)
@AutoConfigureMockMvc
@MockitoBean(types = {WorkspaceMetadataService.class, CommentWordsService.class, GhCliService.class, GitHubPullRequestWriteClient.class})
@DirtiesContext
@Import({TestCiAutofixEndToEnd.E2eConfiguration.class, TestReviewAnswersEndToEnd.Time.class})
@Execution(ExecutionMode.SAME_THREAD)
class TestReviewAnswersEndToEnd
{
    static final String SESSION = "review-answers-session";
    private static final String RULE = "builtin-answer-reviewers";
    private static final String FIXES = "builtin-hand-off-chores";
    private static final long RENAME = 501;
    private static final long WHY = 502;

    @TempDir
    private static Path temporaryDirectory;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private AgentRuleService rules;

    @Autowired
    private RuleObserver observer;

    @Autowired
    private ReviewAnswers answers;

    @Autowired
    private PullRequestTaskService pullRequestTasks;

    @Autowired
    private AgentTaskService tasks;

    @Autowired
    private AgentTurnService turns;

    @Autowired
    private AgentTurnStore turnStore;

    @Autowired
    private TaskPublicationService publications;

    @Autowired
    private DevelopmentFollowupCoordinator deliveries;

    @Autowired
    private ScriptedAgent agent;

    @Autowired
    private PullRequestJpaRepository pullRequests;

    @Autowired
    private PrDetailStore details;

    @Autowired
    private WorkspaceStore workspaces;

    @Autowired
    private HostingIdentityStore identities;

    @Autowired
    private MovableClock clock;

    @MockitoBean
    private PullRequestRefreshService refresh;

    @MockitoBean
    private GitHubPullRequestReadClient gitHub;

    @MockitoSpyBean
    private PullRequestService reads;

    @MockitoSpyBean
    private WorkspaceHostingService hosting;

    @MockitoSpyBean
    private HostingConnectionService connections;

    @MockitoSpyBean
    private ModelSettingsService models;

    private CiAutofixE2eHarness harness;
    private CiAutofixE2eHarness.Fixture fixture;
    private E2eGitRepository repository;
    private PullRequestRef pr;
    private Instant written;
    // The comment on the second file, which a reviewer who comes back to it writes anew.
    private long newest;
    private boolean conflicts;
    // What the host was sent, by the comment that opens each thread.
    private final Map<Long, String> replies = new ConcurrentHashMap<>();
    private final Map<Long, Boolean> resolved = new ConcurrentHashMap<>();

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry)
    {
        registry.add("spring.datasource.url", () -> "jdbc:sqlite:" + temporaryDirectory.resolve("answers.db") + "?journal_mode=MEMORY&foreign_keys=ON");
        registry.add("shifting.agent.runtime-root", () -> temporaryDirectory.resolve("runtime").toString());
        registry.add("shifting.workspace.root", () -> temporaryDirectory.resolve("workspaces").toString());
    }

    @BeforeEach
    void setUp(@Autowired CiAutofixService ciAutofix, @Autowired WorkflowMonitorJob monitor, @Autowired ScriptedPullRequestCi ci, @Autowired AgentEventService events,
            @Autowired AgentResourceService resources, @Autowired HostingCredentialStore credentials, @Autowired HostingRepositoryJpaRepository repositories,
            @Autowired WorkspacePaths paths)
            throws InterruptedException
    {
        // The rules are checked on a thread of their own. A check the last test left running would take up a stub below that's half made.
        CountDownLatch checked = new CountDownLatch(1);
        ((BackgroundWorker) requireNonNull(ReflectionTestUtils.getField(observer, "worker"))).run("The last check didn't end", checked::countDown);
        assertThat(checked.await(30, TimeUnit.SECONDS)).isTrue();
        agent.reset();
        // A rule starts only so often in a day, and the tests share its record.
        clock.advance(Duration.ofDays(1));
        // The saved sign-in, which nothing checks with the host.
        doAnswer(call -> hosting.storedRead(call.getArgument(0))).when(hosting).captureRead(anyString());
        doReturn(Optional.of("author")).when(hosting).viewerLogin(anyString());
        doReturn(RepositoryVisibility.PUBLIC).when(connections).visibility(any(), anyString());
        doReturn(new AgentModelSetting(AgentModelType.DEVELOPMENT, false, ScriptedAgent.LANE.value(), "Scripted", "scripted", "Scripted", Optional.empty()))
                .when(models).agentModel(any(), any());
        doNothing().when(models).validateSelection(anyString(), anyString(), any(), any());
        newest = WHY;
        doAnswer(_ -> ImmutableSet.of(RENAME, newest)).when(reads).reviewCommentsByPushers(anyString(), anyInt());
        doNothing().when(reads).warmDetail(any(PullRequestRead.class), any());
        doAnswer(call -> replies.put(call.getArgument(2), call.getArgument(3))).when(reads).replyToReviewComment(anyString(), anyInt(), anyLong(), anyString());
        doAnswer(call -> resolved.put(call.getArgument(2), call.getArgument(3))).when(reads).setReviewThreadResolved(anyString(), anyInt(), anyLong(), anyBoolean());
        doAnswer(_ -> {
            RepoRef on = RepoRef.of(pr.owner(), pr.repo());
            String base = E2eGitRepository.git(repository.bareRemote(), "rev-parse", E2eGitRepository.BASE_REF);
            return new PullRequestIdentity(pr, "https://github.com/" + pr.repoFullName() + "/pull/" + pr.number(), on, E2eGitRepository.HEAD_REF, repository.remoteHead(), on,
                    E2eGitRepository.BASE_REF, base, PullRequestIdentity.State.OPEN, false, "author");
        }).when(gitHub).fetchPullRequestIdentity(anyString(), any());
        // The host shows a push once the pull request is read again.
        doAnswer(_ -> {
            save(repository.remoteHead());
            return null;
        }).when(refresh).refreshDetail(any(PullRequestRead.class));

        harness = new CiAutofixE2eHarness(ciAutofix, monitor, ci, agent, tasks, turns, events, resources, pullRequests, identities, credentials, repositories, details,
                workspaces, paths, clock);
        fixture = harness.createFixture("answers");
        repository = fixture.repository();
        pr = repository.pullRequest();
        E2eGitRepository.git(repository.bareRemote(), "update-ref", "refs/pull/" + pr.number() + "/head", repository.initialHeadSha());
        agent.bind(pr);
        turnOn(RULE);
        written = clock.instant();
        PullRequestEntity row = pullRequests.findById(fixture.prId()).orElseThrow();
        row.setHtmlUrl("https://github.com/" + pr.repoFullName() + "/pull/" + pr.number());
        row.setState("open");
        row.setCreatedAt(clock.instant());
        row.setUpdatedAt(clock.instant());
        pullRequests.saveAndFlush(row);
        save(repository.initialHeadSha());
    }

    @AfterEach
    void tearDown()
    {
        task().ifPresent(task -> turns.stopRuntime(task.id(), turns.stopImpact(task.id()).generation()));
        harness.close();
    }

    @Test
    void autoReviewFixWaitsForTheReviewerCardAndThenStartsOneTurn(@Autowired ReviewFixService fixes)
            throws Exception
    {
        var launch = new PullRequestTaskService.Launch(ScriptedAgent.LANE.value(), "scripted", Optional.empty(), Optional.of(AutomationLevel.REVIEW_FIX), Optional.empty());
        AgentTask task = pullRequestTasks.assign(fixture.workspaceId(), pr.repoFullName(), pr.number(), false, Optional.of(launch));
        written = clock.instant();
        save(repository.initialHeadSha());
        doReturn(ImmutableMap.of(RENAME, false, WHY, false)).when(reads).reviewCommentPermissions(any());
        doAnswer(call -> reads.getPullRequestDetail(call.getArgument(0))).when(reads).refreshForAction(any());
        fixes.request(task);
        assertThat(agent.turns()).isEmpty();

        String path = "/agent/tasks/" + task.id() + "/review-fix-approval";
        JsonNode request = json.readTree(mvc.perform(get(path).param("workspaceId", fixture.workspaceId()).header(AgentController.SESSION_HEADER, SESSION))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
        String id = request.path("requestId").asText();
        assertThat(request.path("author").asText()).isEqualTo("riley");
        assertThat(request.at("/comments/0/comment").asText()).isEqualTo("Say whose target it is.");
        assertThat(request.at("/comments/1/path").asText()).isEqualTo("last.txt");
        assertThat(notices()).singleElement().satisfies(notice -> {
            assertThat(notice.path("id").asText()).isEqualTo("review-fix:" + task.id() + ":" + id);
            assertThat(notice.path("kind").asText()).isEqualTo("APPROVAL");
        });

        agent.enqueueReported(pr, _ -> {}, new DevelopmentResultReport(false, Optional.of("Waiting for the next change.")));
        mvc.perform(post(path).param("workspaceId", fixture.workspaceId()).header(AgentController.SESSION_HEADER, SESSION).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(ImmutableMap.of("requestId", id, "approve", true)))).andExpect(status().isNoContent());
        await(() -> !agent.turns().isEmpty() && turnStore.findActive(task.id()).isEmpty());
        assertThat(agent.turns()).singleElement().satisfies(turn -> assertThat(turn.message()).contains("Say whose target it is.", "Why does this file exist?"));
        mvc.perform(get(path).param("workspaceId", fixture.workspaceId()).header(AgentController.SESSION_HEADER, SESSION)).andExpect(status().isNoContent());
        assertThat(notices()).noneMatch(notice -> notice.path("id").asText().startsWith("review-fix:"));
    }

    @Test
    void preparesTheAnswersOnThisMacAndSendsThemWithOneClick()
            throws Exception
    {
        agent.enqueueReported(pr, worktree -> commit(worktree, "their target\n", "Say whose target it is"), report(
                new ReviewThreadReply(RENAME, "done", true, Optional.of("TargetTest"), Optional.empty()), new ReviewThreadReply(WHY, "it is read at startup", false)));
        prepared();

        ScriptedAgent.TurnCall asked = agent.turns().getFirst();
        assertThat(asked.message()).contains("Say whose target it is.", "Why does this file exist?");
        assertThat(asked.instructions()).contains("Shifting holds what this turn does");
        assertThat(repository.remoteHead()).isEqualTo(repository.initialHeadSha());
        assertThat(replies).isEmpty();
        assertThat(notices()).singleElement().satisfies(notice -> {
            assertThat(notice.get("id").asText()).startsWith("answers:");
            assertThat(notice.get("message").asText()).isEqualTo("2 answers to reviewers are ready. Nothing is sent before you click.");
        });
        JsonNode card = card().orElseThrow();
        assertThat(card.get("state").asText()).isEqualTo("READY");
        assertThat(card.get("commits").asInt()).isEqualTo(1);
        assertThat(card.at("/tests/result").asText()).isEqualTo("PASSED");
        assertThat(card.at("/answers/0/change/patch").asText()).contains("-target", "+their target");
        assertThat(card.at("/answers/0/test").asText()).isEqualTo("TargetTest");
        assertThat(card.at("/answers/1/reply").asText()).isEqualTo("it is read at startup");

        String head = card.get("head").asText();
        JsonNode sent = send(head, ImmutableMap.of(Long.toString(RENAME), "renamed it", Long.toString(WHY), "it is read at startup"), ImmutableMap.of());
        assertThat(sent).isEqualTo(json.readTree("{\"commits\":1,\"replies\":2,\"failed\":0,\"changing\":false}"));
        assertThat(repository.remoteHead()).isEqualTo(head);
        assertThat(replies).containsExactlyInAnyOrderEntriesOf(ImmutableMap.of(RENAME, "renamed it", WHY, "it is read at startup"));
        assertThat(resolved).containsExactlyEntriesOf(ImmutableMap.of(RENAME, true));
        assertThat(card()).isEmpty();
        assertThat(notices()).isEmpty();

        // The user changed one reply first, which the rule's record says.
        await(() -> {
            observer.check();
            return judged(RULE, RuleRun.Verdict.EDITED);
        });
    }

    @Test
    void whatWaitsGoesOutWithTheUsersOwnWordsToItsTask()
            throws Exception
    {
        agent.enqueueReported(pr, worktree -> commit(worktree, "their target\n", "Say whose target it is"), report(
                new ReviewThreadReply(RENAME, "done", true), new ReviewThreadReply(WHY, "done", true)));
        prepared();
        AgentTask task = task().orElseThrow();
        String head = card().orElseThrow().get("head").asText();

        // The agent finds nothing left to change, and is told that the push comes after its turn.
        String words = "fix the comments and merge it";
        agent.enqueueReported(pr, _ -> assertThat(publications.push(task.id(), turnStore.findActive(task.id()).orElseThrow().id(), Optional.of(words)).execute().get())
                .startsWith("Nothing was pushed now"), new DevelopmentResultReport(true, Optional.empty()));
        agent.enqueueReported(pr, _ -> deliveries.publishDraftPullRequest(task.id().toString(), "Add the target", ""), new DevelopmentResultReport(true, Optional.empty()));
        TaskInput.send(turns, task.id(), tasks.get(task.id()).version(), typed(words), "user:words", false, Optional.empty());
        await(() -> {
            answers.check();
            return replies.size() == 2;
        });

        assertThat(agent.turns().get(1).instructions()).contains("has not sent it yet: comment " + RENAME + " answered with “done”; comment " + WHY + " answered with “done”");
        assertThat(repository.remoteHead()).isEqualTo(head);
        assertThat(replies).containsExactlyInAnyOrderEntriesOf(ImmutableMap.of(RENAME, "done", WHY, "done"));
        await(() -> resolved.keySet().equals(ImmutableSet.of(RENAME, WHY)));
        assertThat(card()).isEmpty();
        assertThat(notices()).noneMatch(notice -> notice.get("id").asText().startsWith("answers:"));
        await(() -> {
            observer.check();
            return judged(RULE, RuleRun.Verdict.AGREED);
        });
    }

    @Test
    void aRuleTheUserLetSendAnswersTheReviewerToTheEnd()
            throws Exception
    {
        // The other tests here share its records.
        int earlier = timesTheRuleActed();
        step(RULE, RuleAsk.Step.PUSH);
        agent.enqueueReported(pr, worktree -> commit(worktree, "their target\n", "Say whose target it is"), report(
                new ReviewThreadReply(RENAME, "done", true), new ReviewThreadReply(WHY, "done", true)));
        clock.advance(Duration.ofMinutes(6));
        await(() -> {
            observer.check();
            answers.check();
            return replies.size() == 2;
        });

        assertThat(agent.turns().getFirst().message()).contains("Everyone may read the repository your commits go to.");
        assertThat(repository.commitSubjects()).endsWith("Say whose target it is");
        assertThat(repository.remoteHead()).isNotEqualTo(repository.initialHeadSha());
        await(() -> resolved.keySet().equals(ImmutableSet.of(RENAME, WHY)));
        assertThat(notices()).noneMatch(notice -> notice.get("id").asText().startsWith("answers:"));
        // The run is saved once its agent was given the work, so a quick agent may be done before it.
        await(() -> timesTheRuleActed() == earlier + 1);
        // The task tells which rule its message came from, and the rules tell how much each of them did.
        JsonNode source = json.readTree(mvc.perform(get("/agent/turns/{turn}", turnStore.list(task().orElseThrow().id()).getFirst().id())
                .header(AgentController.SESSION_HEADER, SESSION)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("rule");
        assertThat(source.path("name").asText()).isEqualTo("Answer your reviewers");
        assertThat(source.path("event").asText()).isEqualTo("REVIEWER_COMMENTED");
        assertThat(source.path("run").path("because").asText()).startsWith("2 comments by ");
        assertThat(source.path("run").path("occurredAt").isTextual()).isTrue();

        // The next one says more than that it is done, so it comes to the user.
        newest++;
        written = clock.instant();
        save(repository.remoteHead());
        String before = repository.remoteHead();
        agent.enqueueReported(pr, _ -> {}, report(new ReviewThreadReply(newest, "it is read at startup", false)));
        prepared();
        assertThat(repository.remoteHead()).isEqualTo(before);
        assertThat(replies).doesNotContainKey(newest);
        assertThat(notices()).singleElement().satisfies(notice -> assertThat(notice.get("id").asText()).startsWith("answers:"));
    }

    private int timesTheRuleActed()
    {
        return rules.tallies(Instant.EPOCH).stream().filter(tally -> tally.ruleId().equals(RULE)).mapToInt(RuleTally::times).sum();
    }

    @Test
    void theChangeTheUserPicksIsMadeAndEverythingGoesOutOnceItsTestsPass()
            throws Exception
    {
        ReviewDecision decision = new ReviewDecision("should we drop this file?", ImmutableList.of(
                new ReviewDecision.Choice("Drop it", "Nothing reads it", "dropped it", true),
                new ReviewDecision.Choice("Keep it", "A script may read it", "keeping it for now", false)));
        agent.enqueueReported(pr, worktree -> commit(worktree, "their target\n", "Say whose target it is"), report(
                new ReviewThreadReply(RENAME, "done", true), new ReviewThreadReply(WHY, "dropped it", false, Optional.empty(), Optional.of(decision))));
        prepared();
        JsonNode card = card().orElseThrow();
        assertThat(card.at("/answers/1/decision/question").asText()).isEqualTo("should we drop this file?");

        agent.enqueueReported(pr, worktree -> {
            E2eGitRepository.git(worktree, "rm", "last.txt");
            E2eGitRepository.git(worktree, "commit", "-m", "Drop the unread file");
        }, report(new ReviewThreadReply(RENAME, "done", true), new ReviewThreadReply(WHY, "removed", true)));
        JsonNode sent = send(card.get("head").asText(), ImmutableMap.of(Long.toString(RENAME), "done"), ImmutableMap.of(Long.toString(WHY), 0));
        assertThat(sent.get("changing").asBoolean()).isTrue();
        assertThat(repository.remoteHead()).isEqualTo(repository.initialHeadSha());

        await(() -> {
            answers.check();
            return replies.size() == 2;
        });
        assertThat(agent.turns().getLast().message()).contains("“Drop it” for comment " + WHY);
        assertThat(repository.commitSubjects()).endsWith("Say whose target it is", "Drop the unread file");
        assertThat(replies).containsExactlyInAnyOrderEntriesOf(ImmutableMap.of(RENAME, "done", WHY, "dropped it"));
        await(() -> resolved.keySet().equals(ImmutableSet.of(RENAME, WHY)));
    }

    @Test
    void mendsThePullRequestBesideTheAnswersAndSendsBothWithOneClick()
            throws Exception
    {
        turnOn(FIXES);
        PullRequestEntity passing = pullRequests.findById(fixture.prId()).orElseThrow();
        passing.setCiStatus(PullRequestDetail.CiStatus.PASSING);
        pullRequests.saveAndFlush(passing);
        agent.enqueueReported(pr, worktree -> commit(worktree, "their target\n", "Say whose target it is"), report(
                new ReviewThreadReply(RENAME, "done", true), new ReviewThreadReply(WHY, "it is read at startup", false)));
        prepared();

        // The base branch changes the same line, and the checks fail.
        String base = repository.commitOnBase("target.txt", "base target\n", "Name the base target");
        conflicts = true;
        PullRequestEntity row = pullRequests.findById(fixture.prId()).orElseThrow();
        row.setCiStatus(PullRequestDetail.CiStatus.FAILING);
        row.setCiStatusSince(clock.instant());
        row.setMergeable(false);
        row.setMergeableState("dirty");
        pullRequests.saveAndFlush(row);
        agent.enqueueReported(pr, worktree -> E2eGitRepository.git(worktree, "rebase", "-X", "theirs", "origin/" + E2eGitRepository.BASE_REF),
                new DevelopmentResultReport(true, Optional.of("Main named the same target. I kept your name."), ImmutableList.of(), Optional.empty(),
                        Optional.of(new TestRun(TestRun.Result.PASSED, Optional.empty()))));
        await(() -> {
            observer.check();
            answers.check();
            return answers.view(task().orElseThrow()).flatMap(AnswersView::fix).filter(AnswersView.Fix::ready).isPresent();
        });

        assertThat(agent.turns().getLast().message()).contains("The checks failed on its last push.", "first rebase it onto origin/" + E2eGitRepository.BASE_REF);
        assertThat(repository.remoteHead()).isEqualTo(repository.initialHeadSha());
        assertThat(notices()).singleElement().satisfies(notice -> assertThat(notice.get("message").asText())
                .isEqualTo("A fix and 2 answers to reviewers are ready. Nothing is sent before you click."));
        JsonNode card = card().orElseThrow();
        assertThat(card.at("/fix/chore").asText()).isEqualTo("FAILING_CHECKS");
        assertThat(card.at("/fix/said").asText()).isEqualTo("Main named the same target. I kept your name.");
        assertThat(card.get("onto").asText()).isEqualTo(E2eGitRepository.BASE_REF);
        // Only the file in conflict changed, and what the base branch brought is not the pull request's.
        assertThat(card.at("/answers/0/change/patch").asText()).contains("-base target", "+their target");
        assertThat(card.get("otherFiles")).isEmpty();

        String head = card.get("head").asText();
        assertThat(send(head, ImmutableMap.of(), ImmutableMap.of()).get("replies").asInt()).isEqualTo(2);
        assertThat(repository.remoteHead()).isEqualTo(head);
        assertThat(repository.mergeBaseWithHead(base)).isEqualTo(base);
        assertThat(repository.commitSubjects()).endsWith("Say whose target it is");
        assertThat(replies).containsOnlyKeys(RENAME, WHY);
        assertThat(card()).isEmpty();
        await(() -> {
            observer.check();
            return judged(FIXES, RuleRun.Verdict.AGREED) && judged(RULE, RuleRun.Verdict.AGREED);
        });
    }

    @Test
    void twoRoundsOfAnswersTheUserDoesNotSendStopTheRuleUntilTheyHaveItGoOn()
            throws Exception
    {
        for (int round = 1; round <= 2; round++) {
            agent.enqueueReported(pr, _ -> {}, report(new ReviewThreadReply(RENAME, "it is ours", false), new ReviewThreadReply(newest, "it is read at startup", false)));
            prepared();
            mvc.perform(post("/agent/tasks/{task}/answers/keep", task().orElseThrow().id()).param("workspaceId", fixture.workspaceId())
                    .header(AgentController.SESSION_HEADER, SESSION)).andExpect(status().is2xxSuccessful());
            int declined = round;
            await(() -> {
                observer.check();
                return runs(RULE).stream().filter(run -> run.verdict() == RuleRun.Verdict.DISAGREED).count() == declined;
            });
            newest++;
            written = clock.instant();
            save(repository.initialHeadSha());
        }

        JsonNode question = ImmutableList.copyOf(listed()).stream().filter(notice -> notice.get("id").asText().startsWith("rule:" + RULE + ":")).collect(onlyElement());
        assertThat(question.at("/ruleAsk/step").asText()).isEqualTo("KEEP");
        assertThat(question.at("/ruleAsk/rule/stopped").asBoolean()).isTrue();
        assertThat(question.at("/ruleAsk/cases")).hasSize(2);
        // The reviewer came back once more, and nothing starts.
        clock.advance(Duration.ofMinutes(6));
        for (int look = 0; look < 10; look++) {
            observer.check();
            Thread.sleep(50);
        }
        assertThat(runs(RULE)).hasSize(2);
        assertThat(replies).isEmpty();

        agent.enqueueReported(pr, _ -> {}, report(new ReviewThreadReply(RENAME, "it is ours", false), new ReviewThreadReply(newest, "it is read at startup", false)));
        rules.turnOn(RULE, RuleAsk.Step.valueOf(question.at("/ruleAsk/step").asText()), question.at("/ruleAsk/rule/version").asLong());
        prepared();
        assertThat(runs(RULE)).hasSize(3);
    }

    /** Lets the reviewer fall quiet, and the minutes pass until the agent's answers are the user's to send. */
    private void prepared()
    {
        clock.advance(Duration.ofMinutes(6));
        await(() -> {
            observer.check();
            answers.check();
            return task().filter(task -> answers.asking().containsKey(task.id().toString())).isPresent();
        });
    }

    private Optional<AgentTask> task()
    {
        return pullRequestTasks.find(fixture.workspaceId(), pr.repoFullName(), pr.number());
    }

    /** The user agreed to it, and an event counts from then. */
    private void turnOn(String rule)
    {
        step(rule, RuleAsk.Step.TURN_ON);
    }

    private void step(String rule, RuleAsk.Step step)
    {
        rules.turnOn(rule, step, rules.list().stream().filter(each -> each.id().equals(rule)).collect(onlyElement()).version());
    }

    private boolean judged(String rule, RuleRun.Verdict verdict)
    {
        return runs(rule).stream().anyMatch(run -> run.verdict() == verdict);
    }

    /** What the rule recorded about this test's pull request. */
    private List<RuleRun> runs(String rule)
    {
        return rules.record(rule).stream().filter(run -> run.subject().equals(pr.repoFullName() + "#" + pr.number())).toList();
    }

    private static void await(BooleanSupplier done)
    {
        for (int waited = 0; waited < 600 && !done.getAsBoolean(); waited++) {
            try {
                Thread.sleep(50);
            }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(interrupted);
            }
        }
        assertThat(done.getAsBoolean()).isTrue();
    }

    private Optional<JsonNode> card()
            throws Exception
    {
        byte[] body = mvc.perform(get("/agent/tasks/{task}/answers", task().orElseThrow().id()).param("workspaceId", fixture.workspaceId())
                .header(AgentController.SESSION_HEADER, SESSION)).andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsByteArray();
        return body.length == 0 ? Optional.empty() : Optional.of(json.readTree(body));
    }

    private JsonNode send(String head, Map<String, String> words, Map<String, Integer> picked)
            throws Exception
    {
        return json.readTree(mvc.perform(post("/agent/tasks/{task}/answers/send", task().orElseThrow().id()).param("workspaceId", fixture.workspaceId())
                        .header(AgentController.SESSION_HEADER, SESSION).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(ImmutableMap.of("head", head, "replies", words, "picked", picked))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
    }

    /** The pull request's cards on Home. */
    private List<JsonNode> notices()
            throws Exception
    {
        String id = task().orElseThrow().id().toString();
        return ImmutableList.copyOf(listed()).stream().filter(notice -> notice.get("taskId").asText().equals(id)).toList();
    }

    private JsonNode listed()
            throws Exception
    {
        return json.readTree(mvc.perform(get("/agent/notices").header(AgentController.SESSION_HEADER, SESSION)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }

    private static DevelopmentResultReport report(ReviewThreadReply... answers)
    {
        return new DevelopmentResultReport(true, Optional.empty(), ImmutableList.copyOf(answers), Optional.empty(),
                Optional.of(new TestRun(TestRun.Result.PASSED, Optional.empty())));
    }

    private static void commit(Path worktree, String content, String subject)
    {
        try {
            Files.writeString(worktree.resolve("target.txt"), content);
        }
        catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        E2eGitRepository.git(worktree, "commit", "-am", subject);
    }

    /** The pull request as the app last read it: the head, and one comment on each of two files. */
    private void save(String head)
    {
        StoredPrDetail detail = new StoredPrDetail(
                new PrRawDetail("Add the target", "https://github.com/" + pr.repoFullName() + "/pull/" + pr.number(), "open", "author", null, null, clock.instant(), null, "body",
                        ImmutableList.of(), null, ImmutableList.of(), null, false,
                        !conflicts, conflicts ? "dirty" : "clean", 1, 1, 1, 0, ImmutableList.of(), head, E2eGitRepository.HEAD_REF,
                        E2eGitRepository.BASE_REF),
                ImmutableList.of(),
                ImmutableList.of(comment(RENAME, "target.txt", "+target", "Say whose target it is."), comment(newest, "last.txt", "+last", "Why does this file exist?")),
                ImmutableList.of(), ImmutableList.of(), false);
        // Read by the workspace's own account, so no read asks the host again.
        details.setCredentialScope(fixture.prId(), reads.prepareRead(fixture.workspaceId(), pr.repoFullName(), pr.number()).scope());
        details.saveMetadata(fixture.prId(), detail);
        details.saveDiscussion(fixture.prId(), detail, detail.raw().updatedAt());
    }

    private PrTimelineEvent comment(long id, String path, String line, String body)
    {
        String url = "https://github.com/" + pr.repoFullName() + "/pull/" + pr.number() + "#discussion_r" + id;
        return new PrTimelineEvent(id, "review_thread", "riley", written, null, PrTimelinePayload.builder().path(path).line(1).diffHunk("@@ -0,0 +1 @@\n" + line)
                .comments(ImmutableList.of(new PrTimelineComment(id, "riley", null, false, written, body, url, null, null, ImmutableList.of()))).build(), Optional.empty());
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class Time
    {
        @Bean
        @Primary
        MovableClock movableClock()
        {
            return new MovableClock();
        }
    }

    /** The real time, moved on by what the test lets pass. */
    static final class MovableClock
            extends Clock
    {
        private volatile Duration passed = Duration.ZERO;

        void advance(Duration duration)
        {
            passed = passed.plus(duration);
        }

        @Override
        public Instant instant()
        {
            return Instant.now().plus(passed);
        }

        @Override
        public ZoneId getZone()
        {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone)
        {
            return this;
        }
    }
}
