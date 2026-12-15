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

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.RepositoryIdentity;
import io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.GraphQlResponse;
import io.github.shiftinglabs.shifting.core.ci.CiDeliveryChecks;
import io.github.shiftinglabs.shifting.core.domain.PullRequestIdentity;
import io.github.shiftinglabs.shifting.core.domain.PullRequestRef;
import io.github.shiftinglabs.shifting.core.domain.RepoRef;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.get;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphql;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.graphqlData;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.requirePat;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.strictJson;
import static io.github.shiftinglabs.shifting.app.repository.github.GitHubApiSupport.translating;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.isSha;
import static java.util.Objects.requireNonNull;

/** Verifies complete current-head CI and branch requirements without a cached success fallback. */
final class GitHubDeliveryChecks
{
    // Missing fields, explicit nulls and scalar types are distinct evidence; decoding defaults must not imply success.
    private static final ObjectMapper MAPPER = strictJson()
            .withCoercionConfig(LogicalType.Integer, config -> config.setCoercion(CoercionInputShape.String, CoercionAction.Fail))
            .build();
    private static final Set<String> PASSING_CONCLUSIONS = ImmutableSet.of("SUCCESS", "NEUTRAL", "SKIPPED");
    private static final Set<String> FAILED_RESULTS = ImmutableSet.of("FAILURE", "ERROR", "ACTION_REQUIRED", "CANCELLED", "STALE", "STARTUP_FAILURE", "TIMED_OUT");

    private final RestClient gitHubRestClient;
    private final RestClient graphQlRestClient;

    GitHubDeliveryChecks(RestClient gitHubRestClient, RestClient graphQlRestClient)
    {
        this.gitHubRestClient = requireNonNull(gitHubRestClient, "gitHubRestClient is null");
        this.graphQlRestClient = requireNonNull(graphQlRestClient, "graphQlRestClient is null");
    }

    /** Reads complete current-head checks and both classic and ruleset requirements without a cached success fallback. */
    CiDeliveryChecks fetchDeliveryChecks(String pat, PullRequestRef pullRequest)
    {
        requirePat(pat);
        requireNonNull(pullRequest, "pullRequest is null");
        JsonNode first = fetchDeliveryCheckPage(pat, pullRequest, Optional.empty());
        PullRequestIdentity identity = deliveryIdentity(first, pullRequest);
        List<String> waiting = new ArrayList<>();
        List<String> failures = new ArrayList<>();
        try {
            List<RequiredDeliveryCheck> required = new ArrayList<>();
            readClassicRequirements(first.path("baseRef"), required);
            readRulesetRequirements(pat, identity, required);
            inspectMergeChecks(first, waiting, failures);
            Optional<String> rollupState = rollup(first).state();
            List<Check> checks = new ArrayList<>();
            Set<String> unique = new HashSet<>();
            JsonNode page = first;
            Optional<String> cursor = Optional.empty();
            for (int pageNumber = 1; pageNumber <= 10; pageNumber++) {
                checkState(identity.equals(deliveryIdentity(page, pullRequest)), "The pull-request revision changed while checks were being read");
                checkState(first.path("baseRef").equals(page.path("baseRef")), "The base branch or its required checks changed while being read");
                checkState(first.path("potentialMergeCommit").equals(page.path("potentialMergeCommit")), "Test merge commit checks changed while being read");
                Rollup rollup = rollup(page);
                checkState(identity.headSha().equals(rollup.commit().oid()), "Current-head CI evidence is missing or belongs to another revision");
                checkState(rollupState.equals(rollup.state()), "GitHub check results changed during pagination");
                for (Check check : rollup.contexts().nodes()) {
                    checkState(unique.add(check.id()), "GitHub returned duplicate check results during pagination");
                    checks.add(check);
                }
                PageInfo pageInfo = rollup.contexts().pageInfo();
                if (!pageInfo.hasNextPage()) {
                    checkState(checks.size() == rollup.contexts().totalCount(), "GitHub check results are incomplete");
                    evaluateDeliveryChecks(checks, required, waiting, failures);
                    String state = rollup.state().filter(value -> !value.isBlank()).orElseThrow(() -> new IllegalStateException("GitHub omitted state evidence"));
                    if (("FAILURE".equals(state) || "ERROR".equals(state)) && failures.isEmpty()) {
                        failures.add("GitHub's current-head check rollup is " + state);
                    }
                    else if (!"SUCCESS".equals(state)) {
                        waiting.add("GitHub's current-head check rollup is " + state);
                    }
                    return new CiDeliveryChecks(identity, waiting, failures);
                }
                String nextCursor = pageInfo.endCursor().filter(value -> !value.isBlank()).orElseThrow(() -> new IllegalStateException("GitHub omitted endCursor evidence"));
                checkState(!cursor.filter(nextCursor::equals).isPresent(), "GitHub check pagination did not advance");
                checkState(pageNumber < 10, "GitHub checks exceed the complete inspection limit");
                cursor = Optional.of(nextCursor);
                page = fetchDeliveryCheckPage(pat, pullRequest, cursor);
            }
        }
        catch (IllegalArgumentException | IllegalStateException invalid) {
            waiting.add(invalid.getMessage());
        }
        return new CiDeliveryChecks(identity, waiting, failures);
    }

    private JsonNode fetchDeliveryCheckPage(String pat, PullRequestRef pullRequest, Optional<String> cursor)
    {
        String query = """
                query($owner:String!,$name:String!,$number:Int!,$cursor:String){
                  repository(owner:$owner,name:$name){pullRequest(number:$number){
                    number url state isDraft author{login} headRefName headRefOid baseRefName baseRefOid
                    headRepository{nameWithOwner} baseRepository{nameWithOwner}
                    headRef{target{oid}}
                    baseRef{target{oid} branchProtectionRule{requiresStatusChecks requiredStatusChecks{context app{databaseId}}}}
                    potentialMergeCommit{oid statusCheckRollup{commit{oid} state contexts(first:1){totalCount}}}
                    statusCheckRollup{commit{oid} state contexts(first:100,after:$cursor){totalCount pageInfo{hasNextPage endCursor} nodes{
                      __typename ... on CheckRun{id name status conclusion isRequired(pullRequestNumber:$number) checkSuite{app{databaseId slug}}}
                      ... on StatusContext{id context state isRequired(pullRequestNumber:$number)}
                    }}}
                  }}
                }
                """;
        Map<String, Object> variables = new LinkedHashMap<>(ImmutableMap.of("owner", pullRequest.owner(), "name", pullRequest.repo(), "number", pullRequest.number()));
        cursor.ifPresent(value -> variables.put("cursor", value));
        GraphQlResponse<ObjectNode> response = translating(() -> graphqlData(graphql(graphQlRestClient, pat, query, variables), ObjectNode.class));
        if (!response.errors().isEmpty() || response.data().isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "GitHub could not verify current PR checks and branch protection");
        }
        // Each part is decoded where it is checked, so a malformed part fails the same check it always did.
        return response.data().orElseThrow().path("repository").path("pullRequest");
    }

    private static PullRequestIdentity deliveryIdentity(JsonNode page, PullRequestRef pullRequest)
    {
        PullRequestRow row = read(page, PullRequestRow.class, "pull request");
        checkState(row.number() == pullRequest.number(), "GitHub returned another pull request");
        RepoRef headRepository = row.headRepository().ref();
        RepoRef baseRepository = row.baseRepository().ref();
        checkState(baseRepository.equals(RepoRef.of(pullRequest.owner(), pullRequest.repo())), "GitHub returned another base repository");
        checkState(isSha(row.headRefOid()) && isSha(row.baseRefOid()), "GitHub returned an invalid PR revision");
        checkState(row.headRef().flatMap(Ref::target).flatMap(Target::oid).equals(Optional.of(row.headRefOid())), "The pull-request head branch changed or is missing");
        // GitHub records baseRefOid at the last push, so a base branch that moved on since then is normal and leaves head checks valid.
        checkState(row.baseRef().flatMap(Ref::target).flatMap(Target::oid).isPresent(), "The pull-request base branch is missing");
        return new PullRequestIdentity(pullRequest, row.url(), headRepository, row.headRefName(), row.headRefOid(), baseRepository, row.baseRefName(),
                row.baseRefOid(), PullRequestIdentity.State.valueOf(row.state()), row.isDraft(), row.author().login());
    }

    private static void readClassicRequirements(JsonNode baseRef, List<RequiredDeliveryCheck> required)
    {
        Optional<ProtectionRule> rule = read(baseRef, BaseRef.class, "branch-protection").branchProtectionRule();
        if (rule.isEmpty() || !rule.orElseThrow().requiresStatusChecks()) {
            return;
        }
        for (RequiredCheck check : read(baseRef.path("branchProtectionRule"), RequiredChecks.class, "required-check").requiredStatusChecks()) {
            required.add(new RequiredDeliveryCheck(check.context(), check.app().map(RequiredApp::databaseId)));
        }
    }

    /** Only required checks gate CI; GitHub enforces every other rule, such as reviews or a Copilot review, itself when the PR merges. */
    private void readRulesetRequirements(String pat, PullRequestIdentity identity, List<RequiredDeliveryCheck> required)
    {
        boolean complete = GitHubPaginator.forEachPage(10, page -> ImmutableList.copyOf(read(translating(() -> get(gitHubRestClient, pat,
                        uri -> uri.path("/repos/{owner}/{repo}/rules/branches/{branch}").queryParam("per_page", 100).queryParam("page", page)
                                .build(identity.baseRepository().owner(), identity.baseRepository().repo(), identity.baseBranch()))
                        .retrieve()
                        .body(JsonNode.class)), Rule[].class, "active branch rule")),
                rules -> {
                    for (Rule rule : rules) {
                        if ("required_status_checks".equals(rule.type())) {
                            rule.parameters().flatMap(RuleParameters::requiredStatusChecks)
                                    .orElseThrow(() -> new IllegalStateException("GitHub omitted ruleset required checks"))
                                    .forEach(check -> required.add(new RequiredDeliveryCheck(check.context(), check.integrationId())));
                        }
                    }
                });
        checkState(complete, "GitHub active branch rules exceed the complete inspection limit");
    }

    private static void inspectMergeChecks(JsonNode pullRequest, List<String> waiting, List<String> failures)
    {
        Optional<MergeCommit> merge = read(pullRequest, MergeEvidence.class, "test merge commit").potentialMergeCommit();
        if (merge.isEmpty()) {
            waiting.add("Waiting for GitHub to produce the current test merge commit");
            return;
        }
        String mergeSha = merge.orElseThrow().oid();
        checkState(isSha(mergeSha), "GitHub returned an invalid test merge commit");
        Optional<MergeRollup> rollup = merge.orElseThrow().statusCheckRollup();
        if (rollup.isEmpty()) {
            return;
        }
        checkState(mergeSha.equals(rollup.orElseThrow().commit().oid()), "Test merge checks belong to another revision");
        if (rollup.orElseThrow().contexts().totalCount() > 0) {
            String state = rollup.orElseThrow().state().filter(value -> !value.isBlank()).orElseThrow(() -> new IllegalStateException("GitHub omitted state evidence"));
            // GitHub uses merge-commit requirements when that commit has checks; head checks cannot substitute for them.
            if ("FAILURE".equals(state) || "ERROR".equals(state)) {
                failures.add("Test merge commit checks reported " + state + "; Actions Autofix cannot repair this separate check result");
            }
            else if (!"SUCCESS".equals(state)) {
                waiting.add("Test merge commit checks are " + state);
            }
        }
        else {
            waiting.add("Test merge commit check evidence is empty");
        }
    }

    private static void evaluateDeliveryChecks(List<Check> checks, List<RequiredDeliveryCheck> required, List<String> waiting, List<String> failures)
    {
        if (checks.isEmpty()) {
            waiting.add("No current-head CI checks have been reported; required workflows may not run while the PR is draft");
        }
        for (Check check : checks) {
            if (check.passing()) {
                continue;
            }
            if (FAILED_RESULTS.contains(check.result())) {
                boolean actions = check.app().flatMap(CheckApp::slug).filter("github-actions"::equals).isPresent();
                failures.add((actions ? "CI check " : "External CI check ") + check.name() + " reported " + check.result()
                        + (actions ? "" : "; Actions Autofix cannot repair this external check"));
            }
            else {
                waiting.add("Waiting for CI check " + check.name() + " (" + check.result() + ")");
            }
        }
        for (RequiredDeliveryCheck requirement : required) {
            boolean present = checks.stream().anyMatch(check -> requirement.context().equals(check.name()) && check.isRequired()
                    && requirement.appId().map(app -> check.app().flatMap(CheckApp::databaseId).equals(Optional.of(app))).orElse(true));
            if (!present) {
                waiting.add("Required CI check " + requirement.context() + " has not reported from its required source; it may not run while the PR is draft");
            }
        }
    }

    private static Rollup rollup(JsonNode page)
    {
        return read(page, HeadEvidence.class, "current-head check").statusCheckRollup();
    }

    private static <T> T read(JsonNode value, Class<T> type, String evidence)
    {
        try {
            return Optional.ofNullable(MAPPER.treeToValue(value, type)).orElseThrow(() -> new IllegalStateException("GitHub omitted " + evidence + " evidence"));
        }
        catch (JsonProcessingException | IllegalArgumentException invalid) {
            throw new IllegalStateException("GitHub omitted " + evidence + " evidence", invalid);
        }
    }

    private static void checkNotBlank(String value)
    {
        checkText(value, "value");
    }

    private record RequiredDeliveryCheck(String context, Optional<Long> appId) {}

    private record PullRequestRow(
            @JsonProperty(required = true) int number, String url, String state, @JsonProperty(required = true) boolean isDraft, Login author,
            String headRefName, String headRefOid, String baseRefName, String baseRefOid, Repository headRepository, Repository baseRepository,
            Optional<Ref> headRef, Optional<Ref> baseRef)
    {
        private PullRequestRow
        {
            ImmutableList.of(url, state, headRefName, headRefOid, baseRefName, baseRefOid).forEach(GitHubDeliveryChecks::checkNotBlank);
        }
    }

    private record Login(String login)
    {
        private Login
        {
            checkNotBlank(login);
        }
    }

    private record Repository(String nameWithOwner)
    {
        private Repository
        {
            checkNotBlank(nameWithOwner);
        }

        RepoRef ref()
        {
            RepositoryIdentity identity = RepositoryIdentity.valueOf(nameWithOwner);
            return RepoRef.of(identity.owner(), identity.name());
        }
    }

    private record Ref(Optional<Target> target) {}

    private record Target(Optional<String> oid) {}

    private record BaseRef(@JsonProperty(required = true) Optional<ProtectionRule> branchProtectionRule) {}

    private record ProtectionRule(@JsonProperty(required = true) boolean requiresStatusChecks) {}

    private record RequiredChecks(List<RequiredCheck> requiredStatusChecks)
    {
        private RequiredChecks
        {
            requiredStatusChecks = ImmutableList.copyOf(requiredStatusChecks);
        }
    }

    private record RequiredCheck(String context, @JsonProperty(required = true) Optional<RequiredApp> app)
    {
        private RequiredCheck
        {
            checkNotBlank(context);
        }
    }

    private record RequiredApp(@JsonProperty(required = true) long databaseId)
    {
        private RequiredApp
        {
            checkArgument(databaseId > 0, "databaseId is not positive");
        }
    }

    private record Rule(String type, Optional<RuleParameters> parameters)
    {
        private Rule
        {
            checkNotBlank(type);
        }
    }

    private record RuleParameters(@JsonProperty("required_status_checks") Optional<List<RulesetCheck>> requiredStatusChecks) {}

    private record RulesetCheck(String context, @JsonProperty("integration_id") Optional<Long> integrationId)
    {
        private RulesetCheck
        {
            checkNotBlank(context);
            checkArgument(integrationId.orElse(1L) > 0, "integration_id is not positive");
        }
    }

    private record MergeEvidence(@JsonProperty(required = true) Optional<MergeCommit> potentialMergeCommit) {}

    private record MergeCommit(String oid, @JsonProperty(required = true) Optional<MergeRollup> statusCheckRollup) {}

    private record MergeRollup(Commit commit, MergeContexts contexts, Optional<String> state) {}

    private record MergeContexts(@JsonProperty(required = true) int totalCount)
    {
        private MergeContexts
        {
            checkArgument(totalCount >= 0, "totalCount is negative");
        }
    }

    private record Commit(String oid) {}

    private record HeadEvidence(Rollup statusCheckRollup) {}

    private record Rollup(Commit commit, Optional<String> state, Contexts contexts) {}

    private record Contexts(@JsonProperty(required = true) int totalCount, List<Check> nodes, PageInfo pageInfo)
    {
        private Contexts
        {
            nodes = ImmutableList.copyOf(nodes);
        }
    }

    private record PageInfo(@JsonProperty(required = true) boolean hasNextPage, Optional<String> endCursor) {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "__typename")
    @JsonSubTypes({@JsonSubTypes.Type(value = CheckRun.class, name = "CheckRun"), @JsonSubTypes.Type(value = StatusContext.class, name = "StatusContext")})
    private sealed interface Check
            permits CheckRun, StatusContext
    {
        String id();

        String name();

        boolean isRequired();

        /** A finished check run's conclusion, otherwise the reported state. */
        String result();

        boolean passing();

        Optional<CheckApp> app();
    }

    private record CheckRun(String id, String name, String status, Optional<String> conclusion, @JsonProperty(required = true) boolean isRequired,
            Optional<CheckSuite> checkSuite)
            implements Check
    {
        private CheckRun
        {
            ImmutableList.of(id, name, status).forEach(GitHubDeliveryChecks::checkNotBlank);
            checkArgument(!completed(status) || conclusion.filter(value -> !value.isBlank()).isPresent(), "completed check run has no conclusion");
        }

        @Override
        public String result()
        {
            return completed(status) ? conclusion.orElseThrow() : status;
        }

        @Override
        public boolean passing()
        {
            return completed(status) && PASSING_CONCLUSIONS.contains(result());
        }

        @Override
        public Optional<CheckApp> app()
        {
            return checkSuite.flatMap(CheckSuite::app);
        }

        private static boolean completed(String status)
        {
            return "COMPLETED".equals(status);
        }
    }

    private record StatusContext(String id, String context, String state, @JsonProperty(required = true) boolean isRequired)
            implements Check
    {
        private StatusContext
        {
            ImmutableList.of(id, context, state).forEach(GitHubDeliveryChecks::checkNotBlank);
        }

        @Override
        public String name()
        {
            return context;
        }

        @Override
        public String result()
        {
            return state;
        }

        @Override
        public boolean passing()
        {
            return "SUCCESS".equals(state);
        }

        @Override
        public Optional<CheckApp> app()
        {
            return Optional.empty();
        }
    }

    private record CheckSuite(Optional<CheckApp> app) {}

    private record CheckApp(Optional<Long> databaseId, Optional<String> slug) {}
}
