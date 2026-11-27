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
package io.github.shiftinglabs.shifting.app.workspace;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrationFixtures;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingIntegrations;
import io.github.shiftinglabs.shifting.app.service.hosting.HostingReadSession;
import io.github.shiftinglabs.shifting.app.workspace.WorkspaceRelationships.LineNode;
import io.github.shiftinglabs.shifting.core.domain.FetchedPullRequest;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingInstance;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.HostingTarget;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestContentReader;
import io.github.shiftinglabs.shifting.core.hosting.PullRequestWriter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static io.github.shiftinglabs.shifting.core.domain.PullRequest.Origin.OTHER;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.FORBIDDEN;
import static io.github.shiftinglabs.shifting.core.hosting.HostingProvider.GITHUB;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestComposerSuggestionService
{
    private static final Instant NOW = Instant.parse("2026-08-01T00:00:00Z");
    private final WorkspaceHostingService hosting = mock(WorkspaceHostingService.class);
    private final HostingIntegrations integrations = mock(HostingIntegrations.class);
    private final PullRequestContentReader contents = mock(PullRequestContentReader.class);
    private final WorkspaceRelationships relationships = mock(WorkspaceRelationships.class);
    private final ComposerSuggestionService service = new ComposerSuggestionService(hosting, integrations, relationships);

    @BeforeEach
    void setUp()
    {
        when(hosting.storedRead("workspace")).thenReturn(route(1, "account", 10));
        when(integrations.of(any(HostingTarget.class))).thenReturn(HostingIntegrationFixtures.pullRequests(GITHUB, contents, mock(PullRequestWriter.class)));
    }

    @Test
    void listsOneSearchPageOfMergedRequestsInProviderOrder()
    {
        when(contents.search(any(), eq(true), eq(""), eq(1), eq(20))).thenReturn(ImmutableList.of(pr(2, "Merged later"), pr(1, "Merged first")));
        when(contents.search(any(), eq(true), eq(""), eq(2), eq(20))).thenReturn(ImmutableList.of(pr(0, "Merged long ago")));

        assertThat(service.list("workspace", "", 1)).extracting(ComposerSuggestion::number).containsExactly(2, 1);
        assertThat(service.list("workspace", "", 2)).extracting(ComposerSuggestion::number).containsExactly(0);
    }

    @Test
    void searchesTrimmedLowercaseTextAndPutsANumberFirst()
    {
        when(contents.search(any(), eq(true), eq("sact"), eq(1), eq(20))).thenReturn(ImmutableList.of(pr(123, "Improve transactional handling")));
        when(contents.search(any(), eq(true), eq("#123"), eq(1), eq(20)))
                .thenReturn(ImmutableList.of(pr(77, "Mentions it in its body"), pr(123, "Improve transactional handling")));

        assertThat(service.list("workspace", "  SACT  ", 1)).extracting(ComposerSuggestion::number).containsExactly(123);
        assertThat(service.list("workspace", "#123", 1)).extracting(ComposerSuggestion::number).containsExactly(123, 77);
    }

    @Test
    void textWithoutALetterOrDigitReadsNothing()
    {
        assertThat(service.list("workspace", "%", 1)).isEmpty();
        assertThat(service.list("workspace", "a".repeat(101), 1)).isEmpty();
        verifyNoInteractions(hosting, integrations);
    }

    @Test
    void searchesTheRepoLineUpstreamFromEitherEnd()
    {
        List<LineNode> line = ImmutableList.of(new LineNode("upstream", Optional.empty()), new LineNode("fork", Optional.of("upstream")));
        when(relationships.line("fork")).thenReturn(line);
        when(relationships.line("upstream")).thenReturn(line);
        when(hosting.storedRead("upstream")).thenReturn(route(1, "account", 11));
        when(contents.search(any(), eq(true), anyString(), anyInt(), anyInt())).thenReturn(ImmutableList.of(pr(7, "Upstream fix")));

        assertThat(service.list("fork", "", 1)).extracting(ComposerSuggestion::number).containsExactly(7);
        assertThat(service.list("upstream", "", 1)).extracting(ComposerSuggestion::number).containsExactly(7);
        verify(hosting, times(2)).storedRead("upstream");
        verify(hosting, never()).storedRead("fork");
        verify(contents).search(any(), eq(true), anyString(), anyInt(), anyInt());
    }

    @Test
    void cacheKeepsAccountsRepositoriesCredentialScopesQueriesAndPagesSeparate()
    {
        when(contents.search(any(), eq(true), anyString(), anyInt(), eq(20))).thenReturn(
                ImmutableList.of(pr(1, "Account one")),
                ImmutableList.of(pr(2, "Account two")),
                ImmutableList.of(pr(3, "Other credential scope")),
                ImmutableList.of(pr(4, "Other repository")),
                ImmutableList.of(pr(5, "Other query")),
                ImmutableList.of(pr(6, "Other page")));
        assertThat(service.list("workspace", "", 1)).extracting(ComposerSuggestion::number).containsExactly(1);
        when(hosting.storedRead("workspace")).thenReturn(route(2, "account", 10));
        assertThat(service.list("workspace", "", 1)).extracting(ComposerSuggestion::number).containsExactly(2);
        when(hosting.storedRead("workspace")).thenReturn(route(2, "other-scope", 10));
        assertThat(service.list("workspace", "", 1)).extracting(ComposerSuggestion::number).containsExactly(3);
        when(hosting.storedRead("workspace")).thenReturn(route(2, "other-scope", 11));
        assertThat(service.list("workspace", "", 1)).extracting(ComposerSuggestion::number).containsExactly(4);
        assertThat(service.list("workspace", "Query", 1)).extracting(ComposerSuggestion::number).containsExactly(5);
        assertThat(service.list("workspace", "query", 1)).extracting(ComposerSuggestion::number).containsExactly(5);
        assertThat(service.list("workspace", "query", 2)).extracting(ComposerSuggestion::number).containsExactly(6);
        when(hosting.storedRead("workspace")).thenReturn(route(1, "account", 10));
        assertThat(service.list("workspace", "", 1)).extracting(ComposerSuggestion::number).containsExactly(1);
        verify(contents, times(6)).search(any(), eq(true), anyString(), anyInt(), eq(20));
    }

    @Test
    void failedLoadsKeepTheirOriginalFailureAndAreRetried()
    {
        HostingFailure failure = new HostingFailure(FORBIDDEN, "Repository is inaccessible");
        when(contents.search(any(), eq(true), anyString(), anyInt(), anyInt())).thenThrow(failure).thenReturn(ImmutableList.of(pr(1, "Change")));

        assertThatThrownBy(() -> service.list("workspace", "", 1)).isSameAs(failure);
        assertThat(service.list("workspace", "", 1)).extracting(ComposerSuggestion::number).containsExactly(1);
        verify(contents, times(2)).search(any(), eq(true), eq(""), eq(1), eq(20));
    }

    @Test
    void rejectsUnboundedSearchesAndPagesBeforeReading()
    {
        assertThatThrownBy(() -> service.list("workspace", "x".repeat(501), 1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list("workspace", "", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.list("workspace", "", 51)).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(hosting, integrations, relationships);
    }

    private static WorkspaceHostingRead route(long account, String scope, long repository)
    {
        HostingInstance instance = new HostingInstance(1, GITHUB, URI.create("https://github.com"), URI.create("https://api.github.com"));
        HostingRepository repo = new HostingRepository(repository, 1, "100", "owner/project", URI.create("https://github.com/owner/project"),
                URI.create("https://github.com/owner/project.git"), Optional.empty(), Optional.of("main"));
        return new WorkspaceHostingRead(new HostingReadSession(account, scope, new HostingAccess(instance, "token")), repo, "alice");
    }

    private static FetchedPullRequest pr(int number, String title)
    {
        return new FetchedPullRequest((long) number, "owner/project", number, title, "bob", "https://github.com/owner/project/pull/" + number,
                NOW, NOW, OTHER, ImmutableList.of(), ImmutableMap.of(), false, "open", null, null, ImmutableList.of(), null, null, null);
    }
}
