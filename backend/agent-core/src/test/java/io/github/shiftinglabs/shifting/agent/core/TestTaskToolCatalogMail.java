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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalDecision;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import io.github.shiftinglabs.shifting.agent.spi.TaskMailBridge;
import io.github.shiftinglabs.shifting.agent.spi.TaskMailBridge.Mail;
import io.github.shiftinglabs.shifting.agent.spi.TaskPublicationBridge.Prepared;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestTaskToolCatalogMail
{
    private static final AgentPermissionScope ATTENDED = new AgentPermissionScope(AgentPermissionPolicy.AUTO, SessionAccess.FULL, false, true);
    private static final String EMAIL = """
            {"to":["dev@example.org"],"subject":"[DISCUSS] Partition statistics","body":"Hi all,\\n\\nA question."}
            """;
    private final List<ProviderApprovalRequest> cards = new ArrayList<>();
    private final List<Mail> sent = new ArrayList<>();
    private final TaskToolCatalog catalog = AgentTaskFixtures.toolCatalog().taskMail(id -> id.equals("connected") ? Optional.of(new TaskMailBridge(mail ->
            new Prepared(mail.subject() + "\n\n" + mail.body(), () -> {
                sent.add(mail);
                return "Sent.";
            }, Optional.empty()))) : Optional.empty()).build();

    @Test
    void sendsOnlyTheMessageTheUserAllowed()
            throws Exception
    {
        assertThat(tool(ProviderApprovalDecision.deny()).call(EMAIL)).startsWith("Not approved. Nothing was sent.");
        assertThat(tool(ProviderApprovalDecision.expired()).call(EMAIL)).startsWith("Approval expired. Nothing was sent.");
        assertThat(sent).isEmpty();
        cards.clear();

        assertThat(tool(ProviderApprovalDecision.allow()).call(EMAIL)).isEqualTo("Sent.");
        assertThat(cards).singleElement().satisfies(card -> {
            assertThat(card.title()).isEqualTo("Send email");
            assertThat(card.availableDecisions()).containsExactly(ALLOW_ONCE, DENY);
            assertThat(card.requestedPermissions()).containsExactly(TaskMailBridge.SEND);
            assertThat(card.detail()).isEqualTo("[DISCUSS] Partition statistics\n\nHi all,\n\nA question.");
        });
        assertThat(sent).containsExactly(new Mail(Optional.empty(), ImmutableList.of("dev@example.org"), ImmutableList.of(), "[DISCUSS] Partition statistics",
                "Hi all,\n\nA question."));
    }

    @Test
    void onlyTheAttendedRootOfATaskWithAnAccountGetsIt()
    {
        assertThat(tool(ProviderApprovalDecision.deny()).subagents()).isFalse();
        assertThat(session("connected", ATTENDED, ProviderApprovalDecision.deny()).instructions()).contains(TaskMailBridge.SEND, "never guess", "untrusted");
        assertThat(session("unconnected", ATTENDED, ProviderApprovalDecision.deny()).tools()).isEmpty();
        for (AgentPermissionScope scope : ImmutableList.of(ATTENDED.withReview(true), ATTENDED.withAccess(SessionAccess.READ_ONLY),
                ATTENDED.withPolicy(AgentPermissionPolicy.CHERRY_PICK), ATTENDED.withPolicy(AgentPermissionPolicy.CI_AUTOFIX))) {
            assertThat(session("connected", scope, ProviderApprovalDecision.deny()).tools()).extracting(Tool::name).doesNotContain(TaskMailBridge.SEND);
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"{\"to\":[\"dev@example.org\"],\"subject\":\"Hi\"}", "{\"to\":\"dev@example.org\",\"subject\":\"Hi\",\"body\":\"Text\"}",
            "{\"to\":[7],\"subject\":\"Hi\",\"body\":\"Text\"}", "{\"to\":[\"dev@example.org\"],\"subject\":\"Hi\",\"body\":\" \"}",
            "{\"to\":[\"dev@example.org\"],\"subject\":\"Hi\",\"body\":\"Text\",\"words\":\"send it\"}",
            "{\"to\":[\"dev@example.org\"],\"subject\":\"Hi\",\"body\":\"Text\",\"bcc\":[\"hidden@example.org\"]}"})
    void refusesArgumentsTheCardWouldNotShow(String input)
    {
        assertThatThrownBy(() -> tool(ProviderApprovalDecision.allow()).call(input)).isInstanceOf(IllegalArgumentException.class);
        assertThat(cards).isEmpty();
        assertThat(sent).isEmpty();
    }

    private Tool tool(ProviderApprovalDecision decision)
    {
        return session("connected", ATTENDED, decision).tools().getFirst();
    }

    private TaskToolCatalog.SessionTools session(String task, AgentPermissionScope scope, ProviderApprovalDecision decision)
    {
        return catalog.forSession(task, scope, (card, _) -> {
            cards.add(card);
            return CompletableFuture.completedFuture(decision);
        });
    }
}
