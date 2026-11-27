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
package io.github.shiftinglabs.shifting.app.repository.github;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubTeamActivityClient.Collector;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubTeamActivityClient.Comment;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubTeamActivityClient.PublicEvent;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubTeamActivityClient.Subject;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubTeamActivityClient.TimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrRawDetail;
import io.github.shiftinglabs.shifting.core.domain.PrReviewState;
import io.github.shiftinglabs.shifting.core.domain.PrTimelineEvent;
import io.github.shiftinglabs.shifting.core.domain.PrTimelinePayload;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.domain.TeamActivityEvent;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.TeamIdentity;
import io.github.shiftinglabs.shifting.core.hosting.TeamObservation;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.hosting.HostingServer.GITHUB_COM;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class TestGitHubTeamActivityClient
        extends AbstractGitHubClientTest
{
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TeamIdentity IDENTITY = new TeamIdentity(1, "viewer", ImmutableMap.of(2L, "alice"));
    private static final HostingAccess ACCESS = new HostingAccess(new HostingInstance(1, GITHUB_COM.provider(), GITHUB_COM.webBaseUrl(), GITHUB_COM.apiBaseUrl()), "pat");

    private static final String REPO = "https://api.github.test/repos/owner/repo";

    private final GitHubTeamActivityClient client = new GitHubTeamActivityClient(restClient, mock(GitHubAccountClient.class));
    private final Instant time = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @Test
    void deduplicatesCommentAcrossSourcesAndRecognizesExactMentions()
            throws Exception
    {
        String time = Instant.now().toString();
        Collector collector = new Collector(IDENTITY);
        collector.publicEvent(row(PublicEvent.class, """
                {"id":"event-1","type":"IssueCommentEvent","created_at":"%s","repo":{"name":"owner/repo"},
                 "actor":{"id":2,"login":"alice"},"payload":{"action":"created",
                 "issue":{"number":7,"title":"Question","user":{"id":3,"login":"other"}},
                 "comment":{"id":99,"created_at":"%s","user":{"id":2,"login":"alice"},"body":"@viewer please look"}}}
                """.formatted(time, time)));
        collector.comment("owner/repo", 7, row(Comment.class, """
                {"id":99,"created_at":"%s","user":{"id":2,"login":"alice"},"body":"@viewer please look"}
                """.formatted(time)), Optional.empty(), "ISSUE_COMMENT", "REPOSITORY");

        assertThat(collector.result().events()).singleElement().satisfies(event -> {
            assertThat(event.id()).isEqualTo("issue-comment:99");
            assertThat(event.actorId()).isEqualTo(2);
            assertThat(event.viewerInteractionMemberIds()).containsExactly(2L);
            assertThat(event.title()).isEqualTo("Question");
            assertThat(event.url()).isEqualTo("https://github.com/owner/repo/issues/7");
        });
        assertThat(TeamIdentity.mentions("@viewer-other", "viewer")).isFalse();
        assertThat(TeamIdentity.mentions("mail@viewer", "viewer")).isFalse();
        assertThat(TeamIdentity.mentions("Hi @VIEWER!", "viewer")).isTrue();
    }

    @Test
    void preservesAuthorSeparatelyFromMergerAndRejectsUnrelatedOrUnsafeEvents()
            throws Exception
    {
        Collector collector = new Collector(IDENTITY);
        String time = Instant.now().toString();
        collector.pull("owner/repo", row(Subject.class, """
                {"number":7,"title":"PR","user":{"id":2,"login":"alice"},"created_at":"%s","merged_at":"%s",
                 "merged_by":{"id":3,"login":"maintainer"}}
                """.formatted(time, time)), "REPOSITORY");
        TeamActivityEvent merged = collector.result().events().stream().filter(event -> event.kind() == TeamActivityEvent.Kind.PR_MERGED).findFirst().orElseThrow();
        assertThat(merged.actorId()).isEqualTo(3);
        assertThat(merged.subjectAuthorId()).contains(2L);
        assertThat(merged.viewerInteractionMemberIds()).isEmpty();
        collector.publicEvent(row(PublicEvent.class, """
                {"type":"IssuesEvent","created_at":"%s","repo":{"name":"../private"},"actor":{"id":2,"login":"alice"},
                 "payload":{"action":"opened","issue":{"number":8}}}
                """.formatted(time)));
        assertThat(collector.result().events()).hasSize(2);
    }

    @Test
    void deduplicatesReviewRequestsAcrossPublicAndPrivateTimelineByActorsAndTime()
            throws Exception
    {
        Collector collector = new Collector(IDENTITY);
        String time = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        JsonNode subject = MAPPER.readTree("{\"number\":7,\"title\":\"Review this\",\"user\":{\"id\":2,\"login\":\"alice\"}}");
        collector.publicEvent(row(PublicEvent.class, """
                {"id":"111","type":"PullRequestEvent","created_at":"%s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                 "payload":{"action":"review_requested","pull_request":%s,"requested_reviewer":{"id":1,"login":"viewer"}}}
                """.formatted(time, subject)));
        collector.timelineEvent("owner/repo", 7, GitHubTeamActivityClient.decode(subject, Subject.class), row(TimelineEvent.class, """
                {"id":222,"event":"review_requested","created_at":"%s","actor":{"id":2,"login":"alice"},
                 "requested_reviewer":{"id":1,"login":"viewer"}}
                """.formatted(time.replace("Z", ".000Z"))));
        assertThat(collector.result().events()).singleElement().satisfies(event -> {
            assertThat(event.kind()).isEqualTo(TeamActivityEvent.Kind.REVIEW_REQUESTED);
            assertThat(event.viewerInteractionMemberIds()).containsExactly(2L);
            assertThat(event.id()).isEqualTo("review-request:owner/repo#7:2:1:" + time);
        });
    }

    @Test
    void readsPrivateReviewRequestsFromFirstAndLastTimelinePagesAndRetainsValidRowsAfterMalformedRecord()
    {
        String time = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        String summary = """
                {"number":7,"title":"Internal PR","user":{"id":2,"login":"alice"},"created_at":"%s","pull_request":{}}
                """.formatted(time);
        server.expect(request -> assertThat(request.getURI().getPath()).isEqualTo("/repos/owner/repo/issues"))
                .andRespond(withSuccess("[" + summary + "]", MediaType.APPLICATION_JSON));
        server.expect(request -> assertThat(request.getURI().getPath()).isEqualTo("/repos/owner/repo/issues/comments"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(request -> assertThat(request.getURI().getPath()).isEqualTo("/repos/owner/repo/pulls/comments"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.test/repos/owner/repo/pulls/7"))
                .andRespond(withSuccess(summary, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.test/repos/owner/repo/pulls/7/reviews?per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.github.test/repos/owner/repo/issues/7/timeline?per_page=100&page=1"))
                .andRespond(withSuccess("""
                        [{"event":"review_requested","actor":{"id":2,"login":"alice"},"requested_reviewer":{"id":1,"login":"viewer"},
                          "created_at":"invalid-time"}]
                        """, MediaType.APPLICATION_JSON).header("Link", "<https://untrusted.invalid/?page=3>; rel=\"last\""));
        server.expect(requestTo("https://api.github.test/repos/owner/repo/issues/7/timeline?per_page=100&page=3"))
                .andRespond(withSuccess("""
                        [{"id":333,"event":"review_requested","actor":{"id":1,"login":"viewer"},"requested_reviewer":{"id":2,"login":"alice"},
                          "created_at":"%s"}]
                        """.formatted(time), MediaType.APPLICATION_JSON));

        TeamObservation result = client.repositoryActivity(ACCESS, "owner/repo", IDENTITY, 0, (number, updatedAt) -> Optional.empty());
        assertThat(result.events()).filteredOn(event -> event.kind() == TeamActivityEvent.Kind.REVIEW_REQUESTED).singleElement().satisfies(event -> {
            assertThat(event.source()).isEqualTo(TeamActivityEvent.Source.REPOSITORY);
            assertThat(event.actorId()).isEqualTo(1);
            assertThat(event.viewerInteractionMemberIds()).containsExactly(2L);
        });
        assertThat(result.errors()).containsExactly("A malformed GitHub activity record was skipped");
    }

    @Test
    void reusesCompleteSharedDetailsForReviewsRequestsAndMergeWithoutFetchingThoseGroups()
    {
        Instant time = Instant.now().truncatedTo(ChronoUnit.SECONDS);
        String summary = """
                {"number":7,"title":"Internal PR","state":"closed","user":{"id":2,"login":"alice"},
                 "created_at":"%s","updated_at":"%s","pull_request":{}}
                """.formatted(time, time);
        server.expect(request -> assertThat(request.getURI().getPath()).isEqualTo("/repos/owner/repo/issues"))
                .andRespond(withSuccess("[" + summary + "]", MediaType.APPLICATION_JSON));
        server.expect(request -> assertThat(request.getURI().getPath()).isEqualTo("/repos/owner/repo/issues/comments"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        server.expect(request -> assertThat(request.getURI().getPath()).isEqualTo("/repos/owner/repo/pulls/comments"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        PrRawDetail raw = new PrRawDetail("Internal PR", "https://github.com/owner/repo/pull/7", "closed", "alice", null,
                time, time, time, "", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null, false, true, "clean",
                1, 0, 1, 0, ImmutableList.of(), "head", "feature", "main");
        StoredPrDetail cached = new StoredPrDetail(raw,
                ImmutableList.of(new PrReviewState(8L, "viewer", null, false, "APPROVED", time, "Looks good", null, null)),
                ImmutableList.of(
                        new PrTimelineEvent(9L, "review_requested", "alice", time, null, PrTimelinePayload.builder().requestedReviewer("viewer").build(), Optional.empty()),
                        new PrTimelineEvent(10L, "merged", "viewer", time, null, PrTimelinePayload.empty(), Optional.empty())),
                ImmutableList.of(), ImmutableList.of(), false);

        TeamObservation result = client.repositoryActivity(ACCESS, "owner/repo", IDENTITY, 0, (number, updatedAt) -> {
            assertThat(number).isEqualTo(7);
            assertThat(updatedAt).isEqualTo(time);
            return Optional.of(cached);
        });

        assertThat(result.errors()).isEmpty();
        assertThat(result.events()).filteredOn(event -> event.source() == TeamActivityEvent.Source.CACHED_DETAIL)
                .extracting(TeamActivityEvent::kind)
                .contains(TeamActivityEvent.Kind.PR_MERGED, TeamActivityEvent.Kind.PR_REVIEWED, TeamActivityEvent.Kind.REVIEW_REQUESTED);
        assertThat(result.events()).filteredOn(event -> event.kind() == TeamActivityEvent.Kind.PR_MERGED).singleElement().satisfies(event -> {
            assertThat(event.actorId()).isEqualTo(1);
            assertThat(event.subjectAuthorId()).contains(2L);
        });
    }

    @Test
    void readsPublicOnlyEndpointAndPropagatesPartialFailures()
    {
        server.expect(requestTo("https://api.github.test/users/alice/events/public?per_page=100&page=1"))
                .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
        assertThat(client.personActivity(ACCESS, "alice", IDENTITY).errors()).isEmpty();
        assertThatThrownBy(() -> client.repositoryActivity(ACCESS, "owner/..", IDENTITY, 0, (number, updatedAt) -> Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> client.repositoryActivity(ACCESS, "owner/.", IDENTITY, 0, (number, updatedAt) -> Optional.empty())).isInstanceOf(IllegalArgumentException.class);
        Collector collector = new Collector(IDENTITY);
        collector.read("one repository", () -> { throw new IllegalStateException("private response body"); });
        assertThat(collector.result().errors()).containsExactly("one repository: unavailable (IllegalStateException)");
    }

    @Test
    void readsEveryRepositoryRowKind()
    {
        expect("/repos/owner/repo/issues", """
                [{"number":7,"title":"Seven","user":{"id":2,"login":"alice"},"created_at":"%1$s","pull_request":{"merged_at":"%1$s"}},
                 {"number":8,"title":"Bug","user":{"id":3,"login":"other"},"created_at":"%1$s","closed_at":"%1$s","closed_by":{"id":2,"login":"alice"}},
                 {"number":9,"title":null,"user":null,"created_at":"%1$s"},
                 {"number":10,"user":{"id":2,"login":"alice"},"created_at":"not-a-time"}]
                """);
        expect("/repos/owner/repo/issues/comments", """
                [{"id":11,"issue_url":"%2$s/issues/7","html_url":"https://github.com/owner/repo/pull/7#c","user":{"id":2,"login":"alice"},"created_at":"%1$s","body":"@viewer hi"},
                 {"id":12,"issue_url":"%2$s/issues/50","html_url":"https://github.com/owner/repo/pull/50#c","user":{"id":1,"login":"viewer"},"created_at":"%1$s","body":null},
                 {"id":13,"issue_url":"%2$s/issues/51","html_url":"https://github.com/owner/repo/issues/51#c","user":{"id":2},"created_at":"%1$s"},
                 {"id":14,"issue_url":null,"user":{"id":2,"login":"alice"},"created_at":"%1$s"},
                 {"id":0,"issue_url":"%2$s/issues/7","user":{"id":2,"login":"alice"},"created_at":"%1$s"}]
                """);
        expect("/repos/owner/repo/pulls/comments", """
                [{"id":21,"pull_request_url":"%2$s/pulls/7","user":{"id":2,"login":"alice"},"created_at":"%1$s","body":"@VIEWER look"}]
                """);
        expect("/repos/owner/repo/pulls/7", """
                {"number":7,"title":"Seven","user":{"id":2,"login":"alice"},"created_at":"%1$s","merged_at":"%1$s","merged_by":{"id":1,"login":"viewer"}}
                """);
        expect("/repos/owner/repo/pulls/7/reviews", """
                [{"id":31,"state":"APPROVED","user":{"id":1,"login":"viewer"},"submitted_at":"%1$s","body":"ok"},
                 {"id":32,"state":"PENDING","user":{"id":2,"login":"alice"},"submitted_at":"%1$s"},
                 {"id":33,"state":"COMMENTED","user":{"id":2,"login":"alice"},"submitted_at":"%1$s","body":null}]
                """);
        expect("/repos/owner/repo/issues/7/timeline", """
                [{"event":"review_requested","actor":{"id":2,"login":"alice"},"requested_reviewer":{"id":1,"login":"viewer"},"created_at":"%1$s"},
                 {"event":"review_requested","actor":{"id":2,"login":"alice"},"requested_team":{"slug":"core"},"created_at":"%1$s"},
                 {"event":"commented","actor":{"id":2,"login":"alice"},"created_at":"%1$s"}]
                """);

        TeamObservation result = client.repositoryActivity(ACCESS, "owner/repo", IDENTITY, 0, (number, updatedAt) -> Optional.empty());

        assertThat(result.errors()).isEmpty();
        assertThat(result.events()).containsExactly(
                event("owner/repo#7:PR_OPENED", "PR_OPENED", 2, "alice", 7, "Seven", "alice", "REPOSITORY"),
                event("owner/repo#7:PR_MERGED", "PR_MERGED", 1, "viewer", 7, "Seven", "alice", "REPOSITORY"),
                event("owner/repo#8:ISSUE_CLOSED:" + time, "ISSUE_CLOSED", 2, "alice", 8, "Bug", "other", "REPOSITORY"),
                event("issue-comment:11", "PR_COMMENT", 2, "alice", 7, "Seven", "alice", "REPOSITORY", 2L),
                event("issue-comment:12", "PR_COMMENT", 1, "viewer", 50, "owner/repo#50", "", "REPOSITORY"),
                event("issue-comment:13", "ISSUE_COMMENT", 2, "unknown", 51, "owner/repo#51", "", "REPOSITORY"),
                event("review-comment:21", "PR_REVIEW_COMMENT", 2, "alice", 7, "Seven", "alice", "REPOSITORY", 2L),
                event("review:31", "PR_REVIEWED", 1, "viewer", 7, "Seven", "alice", "REPOSITORY", 2L),
                event("review:33", "PR_REVIEWED", 2, "alice", 7, "Seven", "alice", "REPOSITORY"),
                event("review-request:owner/repo#7:2:1:" + time, "REVIEW_REQUESTED", 2, "alice", 7, "Seven", "alice", "REPOSITORY", 2L));
    }

    @Test
    void reusesCachedDetailsAndFallsBackPerGroup()
    {
        expect("/repos/owner/repo/issues", """
                [{"number":7,"title":"Seven","user":{"id":2,"login":"alice"},"created_at":"%1$s","updated_at":"%1$s","pull_request":{}},
                 {"number":8,"title":"Eight","user":{"id":3,"login":"other"},"created_at":"%1$s","updated_at":"%1$s","pull_request":{}}]
                """);
        expect("/repos/owner/repo/issues/comments", "[]");
        expect("/repos/owner/repo/pulls/comments", "[]");
        // #8 names a merger, a reviewer and a requester the identity cannot place, so each of those groups is read from GitHub.
        expect("/repos/owner/repo/pulls/8", """
                {"number":8,"title":"Eight","user":{"id":3,"login":"other"},"created_at":"%1$s","merged_at":"%1$s","merged_by":{"id":2,"login":"alice"}}
                """);
        expect("/repos/owner/repo/pulls/8/reviews", """
                [{"id":81,"state":"APPROVED","user":{"id":2,"login":"alice"},"submitted_at":"%1$s"}]
                """);
        expect("/repos/owner/repo/issues/8/timeline", "[]");
        PrRawDetail raw = new PrRawDetail("Seven", "https://github.com/owner/repo/pull/7", "closed", "alice", null, time, time, time, "", ImmutableList.of(),
                ImmutableMap.of(), ImmutableList.of(), null, false, true, "clean", 1, 0, 1, 0, ImmutableList.of(), "head", "feature", "main");
        StoredPrDetail seven = new StoredPrDetail(raw,
                ImmutableList.of(new PrReviewState(71L, "viewer", null, false, "APPROVED", time, null, null, null),
                        new PrReviewState(72L, "ALICE", null, false, "COMMENTED", time, "@viewer thoughts", null, null),
                        new PrReviewState(null, "alice", null, false, "PENDING", null, null, null, null)),
                ImmutableList.of(
                        new PrTimelineEvent(73L, "review_requested", "alice", time, null, PrTimelinePayload.builder().requestedReviewer("viewer").build(), Optional.empty()),
                        new PrTimelineEvent(74L, "merged", "viewer", time, null, PrTimelinePayload.empty(), Optional.empty())),
                ImmutableList.of(), ImmutableList.of(), false);
        StoredPrDetail eight = new StoredPrDetail(raw,
                ImmutableList.of(new PrReviewState(82L, "stranger", null, false, "APPROVED", time, null, null, null)),
                ImmutableList.of(
                        new PrTimelineEvent(83L, "review_requested", "alice", time, null, PrTimelinePayload.builder().requestedReviewer("stranger").build(), Optional.empty()),
                        new PrTimelineEvent(84L, "merged", "stranger", time, null, PrTimelinePayload.empty(), Optional.empty())),
                ImmutableList.of(), ImmutableList.of(), false);

        TeamObservation result = client.repositoryActivity(ACCESS, "owner/repo", IDENTITY, 0, (number, updatedAt) -> Optional.of(number == 7 ? seven : eight));

        assertThat(result.errors()).isEmpty();
        assertThat(result.events()).containsExactly(
                event("owner/repo#7:PR_OPENED", "PR_OPENED", 2, "alice", 7, "Seven", "alice", "REPOSITORY"),
                event("owner/repo#7:PR_MERGED", "PR_MERGED", 1, "viewer", 7, "Seven", "alice", "CACHED_DETAIL"),
                event("review:71", "PR_REVIEWED", 1, "viewer", 7, "Seven", "alice", "CACHED_DETAIL", 2L),
                event("review:72", "PR_REVIEWED", 2, "alice", 7, "Seven", "alice", "CACHED_DETAIL", 2L),
                event("review-request:owner/repo#7:2:1:" + time, "REVIEW_REQUESTED", 2, "alice", 7, "Seven", "alice", "CACHED_DETAIL", 2L),
                event("owner/repo#8:PR_MERGED", "PR_MERGED", 2, "alice", 8, "Eight", "other", "REPOSITORY"),
                event("review:81", "PR_REVIEWED", 2, "alice", 8, "Eight", "other", "REPOSITORY"));
    }

    @Test
    void readsEveryPublicEventKind()
    {
        server.expect(requestTo("https://api.github.test/users/alice/events/public?per_page=100&page=1")).andRespond(withSuccess("""
                [{"type":"IssueCommentEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"created","issue":{"number":7,"title":"Seven","user":{"id":2,"login":"alice"},"pull_request":{}},
                    "comment":{"id":41,"created_at":"%1$s","user":{"id":2,"login":"alice"},"body":"@viewer"}}},
                 {"type":"IssueCommentEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"created","issue":{"number":8,"title":"Bug","user":{"id":3,"login":"other"}},
                    "comment":{"id":42,"created_at":"%1$s","user":{"id":2,"login":"alice"},"body":"thanks"}}},
                 {"type":"PullRequestReviewCommentEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"created","pull_request":{"number":7,"title":"Seven","user":{"id":2,"login":"alice"}},
                    "comment":{"id":43,"created_at":"%1$s","user":{"id":2,"login":"alice"}}}},
                 {"type":"PullRequestReviewEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"created","pull_request":{"number":12,"title":"Twelve","user":{"id":1,"login":"viewer"}},
                    "review":{"id":44,"state":"approved","submitted_at":"%1$s","user":{"id":2,"login":"alice"}}}},
                 {"type":"PullRequestEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"opened","number":13,"pull_request":{"title":"Thirteen","user":{"id":2,"login":"alice"}}}},
                 {"type":"PullRequestEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"closed","pull_request":{"number":14,"title":"Fourteen","merged":true,"user":{"id":3,"login":"other"}}}},
                 {"type":"PullRequestEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"closed","pull_request":{"number":15,"title":"Fifteen","merged":false,"user":{"id":2,"login":"alice"}}}},
                 {"type":"PullRequestEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"review_requested","pull_request":{"number":16,"title":"Sixteen","user":{"id":2,"login":"alice"}},
                    "requested_reviewer":{"id":1,"login":"viewer"}}},
                 {"type":"IssuesEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"closed","issue":{"number":17,"title":"Seventeen","user":{"id":3,"login":"other"}}}},
                 {"type":"IssuesEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},"payload":{"action":"opened"}},
                 {"type":"PushEvent","created_at":"%1$s","repo":{"name":"owner/repo"},"actor":{"id":2,"login":"alice"},"payload":{}},
                 {"type":"IssuesEvent","created_at":"%1$s","repo":{"name":"owner/../x"},"actor":{"id":2,"login":"alice"},
                  "payload":{"action":"opened","issue":{"number":18}}},
                 {"type":"IssuesEvent","created_at":"%1$s","actor":{"id":2,"login":"alice"}}]
                """.formatted(time), MediaType.APPLICATION_JSON));

        TeamObservation result = client.personActivity(ACCESS, "alice", IDENTITY);

        assertThat(result.errors()).isEmpty();
        assertThat(result.events()).containsExactly(
                event("issue-comment:41", "PR_COMMENT", 2, "alice", 7, "Seven", "alice", "PUBLIC_EVENTS", 2L),
                event("issue-comment:42", "ISSUE_COMMENT", 2, "alice", 8, "Bug", "other", "PUBLIC_EVENTS"),
                event("review-comment:43", "PR_REVIEW_COMMENT", 2, "alice", 7, "Seven", "alice", "PUBLIC_EVENTS"),
                event("review:44", "PR_REVIEWED", 2, "alice", 12, "Twelve", "viewer", "PUBLIC_EVENTS", 2L),
                event("owner/repo#13:PR_OPENED", "PR_OPENED", 2, "alice", 13, "Thirteen", "alice", "PUBLIC_EVENTS"),
                event("owner/repo#14:PR_MERGED", "PR_MERGED", 2, "alice", 14, "Fourteen", "other", "PUBLIC_EVENTS"),
                event("review-request:owner/repo#16:2:1:" + time, "REVIEW_REQUESTED", 2, "alice", 16, "Sixteen", "alice", "PUBLIC_EVENTS", 2L),
                event("owner/repo#17:ISSUE_CLOSED:" + time, "ISSUE_CLOSED", 2, "alice", 17, "Seventeen", "other", "PUBLIC_EVENTS"));
    }

    private TeamActivityEvent event(String id, String kind, long actorId, String actorLogin, int number, String title, String author, String source, Long... direct)
    {
        Optional<String> authorLogin = Optional.of(author).filter(login -> !login.isEmpty());
        return new TeamActivityEvent(id, TeamActivityEvent.Kind.valueOf(kind), actorId, actorLogin, "owner/repo", number, title,
                "https://github.com/owner/repo" + (kind.startsWith("ISSUE_") ? "/issues/" : "/pull/") + number, time,
                authorLogin.map(login -> (long) ImmutableList.of("viewer", "alice", "other").indexOf(login) + 1), authorLogin, TeamActivityEvent.Source.valueOf(source),
                ImmutableList.copyOf(direct));
    }

    private void expect(String path, String body)
    {
        server.expect(request -> assertThat(request.getURI().getPath()).isEqualTo(path))
                .andRespond(withSuccess(body.formatted(time, REPO), MediaType.APPLICATION_JSON));
    }

    private static <T> T row(Class<T> type, String json)
            throws Exception
    {
        return GitHubTeamActivityClient.decode(MAPPER.readTree(json), type);
    }
}
