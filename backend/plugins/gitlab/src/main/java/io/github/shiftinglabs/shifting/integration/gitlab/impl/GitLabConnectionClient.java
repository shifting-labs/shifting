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
package io.github.shiftinglabs.shifting.integration.gitlab.impl;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccess;
import io.github.shiftinglabs.shifting.core.hosting.HostingAccounts;
import io.github.shiftinglabs.shifting.core.hosting.HostingContributions;
import io.github.shiftinglabs.shifting.core.hosting.HostingFailure;
import io.github.shiftinglabs.shifting.core.hosting.HostingPermissions;
import io.github.shiftinglabs.shifting.core.hosting.HostingRepositories;
import io.github.shiftinglabs.shifting.core.hosting.HostingUrls;
import io.github.shiftinglabs.shifting.core.hosting.HostingVersion;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingAccount;
import io.github.shiftinglabs.shifting.core.hosting.RemoteHostingRepository;
import io.github.shiftinglabs.shifting.core.hosting.RepositoryVisibility;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.hosting.HostingFailure.Kind.INVALID_RESPONSE;
import static io.github.shiftinglabs.shifting.integration.gitlab.impl.GitLabHttpClient.encode;
import static java.util.Objects.requireNonNull;

public final class GitLabConnectionClient
        implements HostingAccounts, HostingRepositories
{
    private static final Set<String> MEMBERSHIP_ACTIONS = ImmutableSet.of("joined", "left", "expired");

    private final GitLabHttpClient http;
    private final GitLabRelease release;

    public GitLabConnectionClient(HttpClient http, ObjectMapper mapper, GitLabRelease release)
    {
        this.http = new GitLabHttpClient(http, mapper);
        this.release = requireNonNull(release, "release is null");
    }

    @Override
    public RemoteHostingAccount verify(HostingAccess access)
    {
        GitLabAccountResponse user = http.get(access, "user", Optional.empty(), GitLabAccountResponse.class).body().orElseThrow();
        try {
            checkArgument(user.id() != null && user.id() > 0, "account id must be positive");
            return new RemoteHostingAccount(user.id().toString(), checkText(user.username(), "username"));
        }
        catch (IllegalArgumentException | NullPointerException e) {
            throw new HostingFailure(INVALID_RESPONSE, "GitLab returned invalid account identity");
        }
    }

    @Override
    public Optional<HostingPermissions> checkPermissions(HostingAccess access)
    {
        return Optional.of(new GitLabPermissionReader(http, release.inspectsPersonalTokens()).check(access));
    }

    /** Every GitLab release names itself at /version to any signed-in token. */
    @Override
    public Optional<HostingVersion> serverVersion(HostingAccess access)
    {
        return HostingVersion.parse(http.get(access, "version", Optional.empty(), Version.class).body().orElseThrow().version());
    }

    /** The events of the token's own user, the source of GitLab's profile calendar, less joining or leaving a project or group. */
    @Override
    public Optional<HostingContributions> contributions(HostingAccess access, LocalDate since, ZoneId zone)
    {
        Profile user = http.get(access, "user", Optional.empty(), Profile.class).body().orElseThrow();
        Map<LocalDate, Integer> days = new TreeMap<>();
        // GitLab's after excludes its own day.
        for (Event event : http.pages(access, "events?after=" + since.minusDays(1), Event[].class)) {
            LocalDate day = Instant.parse(event.createdAt()).atZone(zone).toLocalDate();
            if (!MEMBERSHIP_ACTIONS.contains(event.actionName()) && !day.isBefore(since)) {
                days.merge(day, 1, Integer::sum);
            }
        }
        return Optional.of(new HostingContributions(Optional.ofNullable(user.name()).filter(name -> !name.isBlank()).orElse(user.username()),
                Optional.ofNullable(user.avatarUrl()).orElse(""), Optional.ofNullable(user.webUrl()).orElse(""), days));
    }

    @Override
    public List<RemoteHostingRepository> search(HostingAccess access, String query, int limit)
    {
        checkArgument(limit > 0 && limit <= 30, "limit must be between 1 and 30");
        if (query.matches("[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)+")) {
            return ImmutableList.of(findByPath(access, query));
        }
        String filter = query.isEmpty() ? "membership=true&order_by=last_activity_at&sort=desc" : "search=" + encode(query) + "&order_by=name&sort=asc";
        GitLabRepositoryResponse[] repositories = http.get(access, "projects?" + filter + "&per_page=" + limit, Optional.empty(), GitLabRepositoryResponse[].class)
                .body().orElseThrow();
        return Arrays.stream(repositories).limit(limit).map(repository -> repository(access, repository, Optional.empty())).collect(toImmutableList());
    }

    @Override
    public RepositoryVisibility visibility(HostingAccess access, String fullPath)
    {
        HostingUrls.checkRepositoryPath(fullPath);
        var response = http.get(access, "projects/" + encode(fullPath), Optional.empty(), GitLabRepositoryResponse.class).body().orElseThrow();
        return RepositoryVisibility.fromRemote(response.visibility());
    }

    @Override
    public RemoteHostingRepository findByPath(HostingAccess access, String fullPath)
    {
        HostingUrls.checkRepositoryPath(fullPath);
        checkArgument(fullPath.matches("[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)+"), "invalid repository path");
        return repository(access, "projects/" + encode(fullPath), Optional.empty());
    }

    @Override
    public RemoteHostingRepository findById(HostingAccess access, String remoteId)
    {
        checkArgument(checkText(remoteId, "remoteId").matches("[1-9][0-9]*") && Long.parseLong(remoteId) > 0, "invalid project id");
        return repository(access, "projects/" + remoteId, Optional.of(remoteId));
    }

    private RemoteHostingRepository repository(HostingAccess access, String path, Optional<String> expectedId)
    {
        GitLabRepositoryResponse repository = http.get(access, path, Optional.empty(), GitLabRepositoryResponse.class).body().orElseThrow();
        return repository(access, repository, expectedId);
    }

    private static RemoteHostingRepository repository(HostingAccess access, GitLabRepositoryResponse repository, Optional<String> expectedId)
    {
        try {
            checkArgument(repository.id() != null && repository.id() > 0, "repository id must be positive");
            String remoteId = repository.id().toString();
            checkArgument(expectedId.isEmpty() || expectedId.orElseThrow().equals(remoteId), "project id does not match the request");
            String fullPath = checkText(repository.pathWithNamespace(), "pathWithNamespace");
            HostingUrls.checkRepositoryPath(fullPath);
            URI webUrl = HostingUrls.requireWithinBase(URI.create(checkText(repository.webUrl(), "webUrl")), access.server().webBaseUrl());
            URI cloneUrl = HostingUrls.requireWithinBase(URI.create(checkText(repository.httpUrlToRepo(), "httpUrlToRepo")), access.server().webBaseUrl());
            String expectedPath = access.server().webBaseUrl().getPath() + "/" + fullPath;
            checkArgument(webUrl.getPath().equals(expectedPath) && cloneUrl.getPath().equals(expectedPath + ".git"), "project URLs do not match its path");
            return new RemoteHostingRepository(remoteId, fullPath, webUrl, cloneUrl,
                    Optional.ofNullable(repository.sshUrlToRepo()).filter(value -> !value.isBlank()),
                    Optional.ofNullable(repository.defaultBranch()).filter(value -> !value.isBlank()));
        }
        catch (IllegalArgumentException | NullPointerException e) {
            throw new HostingFailure(INVALID_RESPONSE, "GitLab returned invalid repository coordinates");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Version(String version) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Profile(String username, String name, @JsonProperty("avatar_url") String avatarUrl, @JsonProperty("web_url") String webUrl) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record Event(@JsonProperty("action_name") String actionName, @JsonProperty("created_at") String createdAt) {}
}
