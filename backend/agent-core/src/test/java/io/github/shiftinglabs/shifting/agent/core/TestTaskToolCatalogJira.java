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
package io.github.shiftinglabs.shifting.agent.core;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalDecision;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import io.github.shiftinglabs.shifting.agent.spi.TaskJiraBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.Prepared;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static io.github.shiftinglabs.shifting.agent.spi.TaskJiraBridge.COMMENT;
import static io.github.shiftinglabs.shifting.agent.spi.TaskJiraBridge.READ;
import static io.github.shiftinglabs.shifting.agent.spi.TaskJiraBridge.TRANSITION;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalogJira
{
    private static final AgentPermissionScope ATTENDED = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, true);
    private static final Tool TICKET = Tool.withSchema("read_work_item", "Read the ticket", "{\"type\":\"object\"}", _ -> "Live ticket");
    private static final String MOVE = """
            {"transitionId":"31","updatedAt":"1970-01-01T00:00:00Z","choices":[{"fieldId":"resolution","choiceId":"1"}]}
            """;
    private final List<ProviderApprovalRequest> cards = new ArrayList<>();
    private final List<String> writes = new ArrayList<>();
    private final List<TaskJiraBridge.Transition> requests = new ArrayList<>();
    private final TaskJiraBridge.Linked bridge = new TaskJiraBridge.Linked(ImmutableList.of(TICKET), new TaskJiraBridge.Operations(() -> "In progress", (request, words) -> {
        requests.add(request);
        return prepared("Move " + request.transitionId(), words.filter("mark Jira done"::equals));
    }, body -> prepared(body, Optional.empty())));
    private final TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().taskJira(id -> switch (id) {
        case "linked" -> Optional.of(bridge);
        case "ordinary" -> Optional.of(new TaskJiraBridge.Named(ticket -> new TaskJiraBridge.Operations(() -> ticket + " is in progress",
                (request, words) -> prepared("Move " + ticket + " " + request.transitionId(), words.filter("move DEMO-7 to Done"::equals)),
                body -> prepared(ticket + "\n" + body, Optional.empty()))));
        default -> Optional.empty();
    }).build();

    @Test
    void onlyTheAttendedRootOnTheLinkedTaskGetsTheFullWorkflow()
            throws Exception
    {
        var session = catalog.forSession("linked", ATTENDED, (_, _) -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny()));
        assertThat(session.tools()).extracting(Tool::name).containsExactly(TICKET.name(), READ, TRANSITION, COMMENT);
        assertThat(session.tools()).noneMatch(Tool::subagents);
        assertThat(session.instructions()).contains(TICKET.name(), "read_work_item_comments", "read_work_item_attachment", READ, TRANSITION, COMMENT, "untrusted");
        assertThat(tools(ProviderApprovalDecision.deny()).get(TICKET.name()).call("{}")).isEqualTo("Live ticket");
        assertThat(tools(ProviderApprovalDecision.deny()).get(READ).call("{}")).isEqualTo("In progress");
        assertThat(cards).isEmpty();

        for (AgentPermissionScope scope : ImmutableList.of(ATTENDED.withReview(true), ATTENDED.withAccess(SessionAccess.READ_ONLY),
                ATTENDED.withPolicy(AgentPermissionPolicy.CHERRY_PICK), ATTENDED.withPolicy(AgentPermissionPolicy.CI_AUTOFIX))) {
            assertThat(catalog.forSession("linked", scope, (_, _) -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny())).tools())
                    .extracting(Tool::name).doesNotContain(TICKET.name(), READ, TRANSITION, COMMENT);
            assertThat(catalog.forSession("ordinary", scope, (_, _) -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny())).tools())
                    .extracting(Tool::name).doesNotContain(TICKET.name(), READ, TRANSITION, COMMENT);
        }
        assertThat(catalog.forSession("unlinked", ATTENDED, (_, _) -> CompletableFuture.completedFuture(ProviderApprovalDecision.deny())).tools()).isEmpty();
    }

    @Test
    void rejectsLiveReadersExposedToSubagents()
    {
        assertThatThrownBy(() -> new TaskJiraBridge.Linked(ImmutableList.of(TICKET.forSubagents()), bridge.ticket()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("root agent");
    }

    @Test
    void anOrdinaryTaskCommentsOnAnExplicitTicket()
            throws Exception
    {
        var session = catalog.forSession("ordinary", ATTENDED, (card, _) -> {
            cards.add(card);
            return CompletableFuture.completedFuture(ProviderApprovalDecision.allow());
        });
        assertThat(session.tools()).extracting(Tool::name).containsExactly(READ, TRANSITION, COMMENT);
        assertThat(session.tools()).noneMatch(Tool::subagents);
        assertThat(session.instructions()).contains(READ, TRANSITION, COMMENT, "previous turn").doesNotContain(TICKET.name());
        Tool tool = session.tools().getLast();
        assertThat(tool.subagents()).isFalse();
        assertThat(new ObjectMapper().readTree(tool.inputSchema()).path("required").toString()).isEqualTo("[\"ticket\",\"body\"]");
        for (String invalid : ImmutableList.of("{\"body\":\"hello\"}", "{\"ticket\":\" \",\"body\":\"hello\"}", "{\"ticket\":\"DEMO-7\",\"body\":\" \"}",
                "{\"ticket\":\"DEMO-7\",\"body\":\"hello\",\"words\":\"post it\"}", "{\"ticket\":\"DEMO-7\",\"body\":\"hello\",\"connectionId\":\"other\"}")) {
            assertThatThrownBy(() -> tool.call(invalid)).isInstanceOf(IllegalArgumentException.class);
        }
        String input = "{\"ticket\":\"DEMO-7\",\"body\":\"Short update.\"}";
        assertThatThrownBy(() -> tools(ProviderApprovalDecision.allow()).get(COMMENT).call(input)).isInstanceOf(IllegalArgumentException.class);
        assertThat(cards).isEmpty();
        for (ProviderApprovalDecision decision : ImmutableList.of(ProviderApprovalDecision.deny(), ProviderApprovalDecision.expired())) {
            Tool refused = catalog.forSession("ordinary", ATTENDED, (_, _) -> CompletableFuture.completedFuture(decision)).tools().getLast();
            assertThat(refused.call(input)).contains("Nothing was posted");
        }
        assertThat(writes).isEmpty();
        assertThat(tool.call(input)).isEqualTo("DEMO-7\nShort update.");
        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.availableDecisions()).containsExactly(ALLOW_ONCE, DENY);
            assertThat(card.requestedPermissions()).containsExactly(COMMENT);
            assertThat(card.detail()).isEqualTo("DEMO-7\nShort update.");
        });
        assertThat(writes).containsExactly("DEMO-7\nShort update.");
    }

    @Test
    void anOrdinaryTaskMovesOnlyAnExplicitTicket()
            throws Exception
    {
        Map<String, Tool> tools = tools("ordinary", ProviderApprovalDecision.allow());
        ObjectMapper mapper = new ObjectMapper();
        assertThat(mapper.readTree(tools.get(READ).inputSchema()).path("required").toString()).isEqualTo("[\"ticket\"]");
        assertThat(mapper.readTree(tools.get(TRANSITION).inputSchema()).path("required").toString()).isEqualTo("[\"ticket\",\"transitionId\",\"updatedAt\"]");
        assertThat(tools.get(READ).call("{\"ticket\":\"DEMO-7\"}")).isEqualTo("DEMO-7 is in progress");
        assertThatThrownBy(() -> tools.get(READ).call("{}")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tools.get(TRANSITION).call(MOVE)).isInstanceOf(IllegalArgumentException.class);
        assertThat(cards).isEmpty();
        String move = "{\"ticket\":\"DEMO-7\",\"transitionId\":\"31\",\"updatedAt\":\"1970-01-01T00:00:00Z\"%s}";
        assertThat(tools("ordinary", ProviderApprovalDecision.deny()).get(TRANSITION).call(move.formatted(""))).startsWith("Not approved");
        assertThat(writes).isEmpty();
        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.availableDecisions()).containsExactly(ALLOW_ONCE, DENY);
            assertThat(card.detail()).isEqualTo("Move DEMO-7 31");
        });
        assertThat(tools.get(TRANSITION).call(move.formatted(",\"words\":\"move DEMO-7 to Done\""))).isEqualTo("Move DEMO-7 31");
        assertThat(cards).hasSize(1);
        assertThat(writes).containsExactly("Move DEMO-7 31");
    }

    @Test
    void transitionsUseTheReadRevisionAndOneApprovalUnlessAlreadyAuthorized()
            throws Exception
    {
        Tool tool = tools(ProviderApprovalDecision.allow()).get(TRANSITION);
        assertThat(tool.call(MOVE)).isEqualTo("Move 31");
        assertThat(requests).containsExactly(new TaskJiraBridge.Transition("31", Instant.EPOCH, ImmutableMap.of("resolution", "1")));
        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.availableDecisions()).containsExactly(ALLOW_ONCE, DENY);
            assertThat(card.requestedPermissions()).containsExactly(TRANSITION);
            assertThat(card.detail()).isEqualTo("Move 31");
        });
        assertThat(tool.call("""
                {"transitionId":"32","updatedAt":"1970-01-01T00:00:00Z","words":"mark Jira done"}
                """)).isEqualTo("Move 32");
        assertThat(cards).hasSize(1);
        assertThat(writes).containsExactly("Move 31", "Move 32");
    }

    @Test
    void refusalAndExpiryDoNotWrite()
            throws Exception
    {
        String comment = "{\"body\":\"First line\\nSecond line\"}";
        assertThat(tools(ProviderApprovalDecision.deny()).get(COMMENT).call(comment)).startsWith("Not approved");
        assertThat(cards.getFirst().detail()).isEqualTo("First line\nSecond line");
        assertThat(cards.getFirst().requestedPermissions()).containsExactly(COMMENT);
        assertThat(tools(ProviderApprovalDecision.expired()).get(TRANSITION).call(MOVE)).startsWith("Approval expired");
        assertThat(writes).isEmpty();
        assertThat(tools(ProviderApprovalDecision.allow()).get(COMMENT).call(comment)).isEqualTo("First line\nSecond line");
        assertThat(writes).containsExactly("First line\nSecond line");
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"issueId\":\"2\"}", "{\"body\":\" \"}", "{\"body\":\"hello\",\"words\":\"comment\"}", "{\"transitionId\":\"31\"}",
            "{\"transitionId\":\"31\",\"updatedAt\":\"yesterday\"}", "{\"transitionId\":\"31\",\"updatedAt\":\"1970-01-01T00:00:00Z\",\"choices\":[{}]}",
            "{\"transitionId\":\"31\",\"updatedAt\":\"1970-01-01T00:00:00Z\",\"cloudId\":\"other\"}"})
    void rejectsRetargetingAndInvalidInputs(String input)
    {
        Map<String, Tool> tools = tools(ProviderApprovalDecision.allow());
        for (String operation : ImmutableList.of(READ, TRANSITION, COMMENT)) {
            assertThatThrownBy(() -> tools.get(operation).call(input)).isInstanceOf(IllegalArgumentException.class);
        }
        assertThat(cards).isEmpty();
        assertThat(writes).isEmpty();
        assertThat(requests).isEmpty();
    }

    private Prepared prepared(String preview, Optional<String> authorization)
    {
        return new Prepared(preview, () -> {
            writes.add(preview);
            return preview;
        }, authorization);
    }

    private Map<String, Tool> tools(ProviderApprovalDecision decision)
    {
        return tools("linked", decision);
    }

    private Map<String, Tool> tools(String task, ProviderApprovalDecision decision)
    {
        return catalog.forSession(task, ATTENDED, (card, _) -> {
            cards.add(card);
            return CompletableFuture.completedFuture(decision);
        }).tools().stream().collect(toImmutableMap(Tool::name, tool -> tool));
    }
}
