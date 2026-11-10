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

import com.bytequay.app.ci.RoutedGitCommandRunner;
import com.bytequay.app.git.command.GitCommandRunner;
import com.bytequay.core.domain.DiffCommit;
import com.bytequay.core.domain.DiffFile;
import com.bytequay.core.domain.FetchedPullRequest;
import com.bytequay.core.domain.MergeResult;
import com.bytequay.core.domain.PrDiffEtags;
import com.bytequay.core.domain.PrRawDetail;
import com.bytequay.core.domain.PrReviewState;
import com.bytequay.core.domain.PullRequest;
import com.bytequay.core.domain.PullRequestIdentity;
import com.bytequay.core.domain.PullRequestRef;
import com.bytequay.core.domain.RepoRef;
import com.bytequay.core.domain.StoredPrDetail;
import com.bytequay.core.hosting.HostingAccounts;
import com.bytequay.core.hosting.HostingCapabilities;
import com.bytequay.core.hosting.HostingIntegration;
import com.bytequay.core.hosting.HostingRepositories;
import com.bytequay.core.hosting.IssueClient;
import com.bytequay.core.hosting.PullRequestCi;
import com.bytequay.core.hosting.PullRequestContentReader;
import com.bytequay.core.hosting.PullRequestDiscovery;
import com.bytequay.core.hosting.PullRequestFetch;
import com.bytequay.core.hosting.PullRequestReader;
import com.bytequay.core.hosting.PullRequestWriter;
import com.bytequay.core.hosting.RemoteHostingAccount;
import com.bytequay.core.hosting.RemoteHostingRepository;
import com.bytequay.core.hosting.RepositoryMetadataReader;
import com.bytequay.core.hosting.RepositoryVisibility;
import com.bytequay.core.hosting.TeamActivityReader;
import com.bytequay.core.hosting.WriteAuthorization;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static com.bytequay.app.companion.CompanionRequestsFixture.NOW;
import static com.bytequay.core.hosting.HostingProvider.GITHUB;
import static com.google.common.base.Preconditions.checkState;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Real local Git and recording hosting ports; no provider implementation or network transport is reachable. */
final class CompanionIntegrationFixture
{
    static final String REPOSITORY = "example/companion-fixture";
    static final String URL = "https://github.com/" + REPOSITORY + ".git";
    static final Instant TIME = Instant.ofEpochMilli(NOW);
    final PullRequestReader reader = mock(PullRequestReader.class);
    final PullRequestContentReader contents = mock(PullRequestContentReader.class);
    final PullRequestWriter writer = mock(PullRequestWriter.class);
    final HostingIntegration integration;
    final Path repository;
    final String base;
    final String head;
    final Set<Integer> merged = ConcurrentHashMap.newKeySet();
    final Set<Integer> closed = ConcurrentHashMap.newKeySet();
    boolean mergeQueue;
    boolean autoMerge;

    CompanionIntegrationFixture(Path workspace, GitCommandRunner git)
            throws IOException
    {
        Files.createDirectories(workspace);
        repository = workspace.resolve("repository");
        git(git, workspace, "init", "-b", "main", repository.toString());
        git(git, repository, "config", "user.name", "Fixture author");
        git(git, repository, "config", "user.email", "fixture@example.invalid");
        Files.writeString(repository.resolve("README.md"), "Initial fixture\n");
        git(git, repository, "add", "README.md");
        git(git, repository, "commit", "-m", "Initial fixture");
        base = git(git, repository, "rev-parse", "HEAD");
        git(git, repository, "checkout", "-b", "feature");
        Files.writeString(repository.resolve("README.md"), "Initial fixture\nChange under review\n");
        git(git, repository, "commit", "-am", "Add fixture change");
        head = git(git, repository, "rev-parse", "HEAD");
        Path remote = workspace.resolve("origin.git");
        git(git, workspace, "clone", "--bare", repository.toString(), remote.toString());
        git(git, remote, "update-ref", "refs/pull/7/head", head);
        git(git, repository, "remote", "add", "origin", URL);
        git(git, repository, "config", RoutedGitCommandRunner.ROUTE_CONFIG, RoutedGitCommandRunner.route(remote, URL));
        git(git, repository, "update-ref", "refs/remotes/origin/main", base);
        git(git, repository, "checkout", "main");

        HostingAccounts accounts = mock(HostingAccounts.class);
        HostingRepositories repositories = mock(HostingRepositories.class);
        RemoteHostingRepository remoteRepository = new RemoteHostingRepository("101", REPOSITORY, URI.create("https://github.com/" + REPOSITORY),
                URI.create(URL), Optional.empty(), Optional.of("main"));
        when(accounts.verify(any())).thenReturn(new RemoteHostingAccount("viewer", "viewer"));
        when(repositories.findByPath(any(), anyString())).thenReturn(remoteRepository);
        when(repositories.findById(any(), anyString())).thenReturn(remoteRepository);
        when(repositories.visibility(any(), anyString())).thenReturn(RepositoryVisibility.PUBLIC);
        when(reader.fetch(any(), anyInt(), any())).thenAnswer(call -> fetch(call.getArgument(1)));
        when(contents.viewerCanWrite(any())).thenReturn(true);
        when(contents.headRef(anyInt())).thenAnswer(call -> "refs/pull/" + call.getArgument(0) + "/head");
        when(contents.discussion(any(), anyInt(), any())).thenAnswer(call -> new StoredPrDetail(raw(call.getArgument(1)),
                ImmutableList.of(new PrReviewState(1L, "reviewer", "", false, "APPROVED", TIME, "Approved", "", head)),
                ImmutableList.of(), ImmutableList.of(), ImmutableList.of(), true));
        when(contents.checks(any(), anyInt(), anyString(), any(), any(), any())).thenReturn(
                new PullRequestContentReader.Checks(ImmutableList.of(), Optional.empty(), Optional.empty(), true));
        when(contents.diff(any(), anyInt(), any(), any(), any(), any())).thenReturn(new PullRequestContentReader.Diff(
                ImmutableList.of(new DiffFile("README.md", "modified", 1, 0, "@@ -1 +1,2 @@\n Initial fixture\n+Change under review")),
                ImmutableList.of(new DiffCommit(head, base, "Add fixture change", "Fixture author", TIME)), PrDiffEtags.none()));
        when(contents.identity(any(), anyInt())).thenAnswer(call -> identity(call.getArgument(1)));
        when(contents.description(any(), anyInt())).thenReturn("Controlled fixture description");
        when(writer.hasMergeQueue(any(), anyString())).thenAnswer(_ -> mergeQueue);
        when(writer.merge(any(), anyInt(), any(), anyString())).thenAnswer(call -> {
            checkState(head.equals(call.<String>getArgument(3)), "Writer received a different head");
            if (autoMerge) {
                return MergeResult.autoMergeEnabled("Auto-merge accepted by fixture");
            }
            if (mergeQueue) {
                return MergeResult.enqueued("Queued by fixture");
            }
            merged.add(call.getArgument(1));
            return new MergeResult(head, true, "Merged by fixture");
        });
        doAnswer(call -> {
            closed.add(call.getArgument(1));
            return null;
        }).when(writer).close(any(), anyInt());
        when(writer.merge(any(), anyInt(), any(), anyString(), any(WriteAuthorization.class))).thenAnswer(call -> {
            call.<WriteAuthorization>getArgument(4).beforeWrite();
            return writer.merge(call.getArgument(0), call.getArgument(1), call.getArgument(2), call.getArgument(3));
        });
        doAnswer(call -> {
            call.<WriteAuthorization>getArgument(2).beforeWrite();
            writer.close(call.getArgument(0), call.getArgument(1));
            return null;
        }).when(writer).close(any(), anyInt(), any(WriteAuthorization.class));
        integration = new HostingIntegration(GITHUB, Optional.empty(), HostingCapabilities.ALL, accounts, repositories, reader, contents, writer,
                mock(IssueClient.class), mock(RepositoryMetadataReader.class), mock(PullRequestDiscovery.class), mock(PullRequestCi.class), mock(TeamActivityReader.class));
    }

    private PullRequestFetch fetch(int number)
    {
        PrRawDetail raw = raw(number);
        FetchedPullRequest listed = new FetchedPullRequest((long) number, REPOSITORY, number, raw.title(), raw.author(), raw.htmlUrl(), TIME, TIME,
                PullRequest.Origin.OTHER, ImmutableList.of(), ImmutableMap.of(), false, raw.state(), closed.contains(number) ? TIME : null,
                raw.mergedAt(), ImmutableList.of(), true, "clean", "feature");
        return new PullRequestFetch(Optional.of(listed), Optional.empty(), Optional.of(raw));
    }

    private PrRawDetail raw(int number)
    {
        return new PrRawDetail("Fixture PR", "https://github.com/" + REPOSITORY + "/pull/" + number,
                merged.contains(number) || closed.contains(number) ? "closed" : "open", "author", "", TIME, TIME,
                merged.contains(number) ? TIME : null, "Controlled fixture description", ImmutableList.of(), ImmutableMap.of(), ImmutableList.of(), null,
                false, true, "clean", 1, 0, 1, 0, ImmutableList.of(), head, "feature", "main", base);
    }

    private PullRequestIdentity identity(int number)
    {
        RepoRef repo = RepoRef.of("example", "companion-fixture");
        return new PullRequestIdentity(PullRequestRef.of("example", "companion-fixture", number), raw(number).htmlUrl(), repo, "feature", head, repo, "main", base,
                merged.contains(number) ? PullRequestIdentity.State.MERGED : closed.contains(number) ? PullRequestIdentity.State.CLOSED : PullRequestIdentity.State.OPEN,
                false, "author");
    }

    private static String git(GitCommandRunner runner, Path directory, String... arguments)
    {
        var result = runner.run(directory, Duration.ofSeconds(10), ImmutableMap.of(), ImmutableList.copyOf(arguments));
        checkState(result.successful(), "Fixture Git failed: %s", result.output());
        return result.output().strip();
    }

    static GitCommandRunner localGit(Path root)
    {
        RoutedGitCommandRunner routed = new RoutedGitCommandRunner();
        return new GitCommandRunner()
        {
            @Override
            public Result run(Path directory, Duration timeout, Map<String, String> environment, List<String> arguments)
            {
                try {
                    checkState(directory.toRealPath().startsWith(root.toRealPath()), "Git left the isolated fixture root");
                }
                catch (IOException failure) {
                    throw new IllegalStateException("Fixture Git directory is unavailable", failure);
                }
                // URL rewriting reaches only the fixture bare remote; even a missing route cannot fall through to HTTPS or SSH.
                Map<String, String> isolated = ImmutableMap.<String, String>builder().putAll(environment)
                        .put("GIT_ALLOW_PROTOCOL", "file").put("GIT_TERMINAL_PROMPT", "0")
                        .put("GIT_CONFIG_GLOBAL", "/dev/null").put("GIT_CONFIG_NOSYSTEM", "1").buildKeepingLast();
                return routed.run(directory, timeout, isolated, arguments);
            }
        };
    }
}
