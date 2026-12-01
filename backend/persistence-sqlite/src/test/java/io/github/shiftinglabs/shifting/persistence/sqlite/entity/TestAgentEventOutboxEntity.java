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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import io.github.shiftinglabs.shifting.agent.core.AgentEventOutboxPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentEventPayload;
import io.github.shiftinglabs.shifting.agent.core.AgentStorageException;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestAgentEventOutboxEntity
{
    @Test
    void decodesDevelopmentQuestionsWithoutTurningThemIntoCompletion()
    {
        AgentEventPayload.DevelopmentResult report = (AgentEventPayload.DevelopmentResult) inline(
                AgentEventPayload.Kind.DEVELOPMENT_RESULT,
                "{\"readyForDelivery\":false,\"message\":\"Which approach?\"}");
        assertThat(report.readyForDelivery()).isFalse();
        assertThat(report.message()).contains("Which approach?");
    }

    @Test
    void decodesStoredReportsThatCarryALearningSummary()
    {
        // Every report a released version stored has the key: null, or the summary of a summary turn.
        assertThat(inline(AgentEventPayload.Kind.DEVELOPMENT_RESULT, "{\"readyForDelivery\":false,\"message\":\"Which approach?\",\"learningSummary\":null}"))
                .isEqualTo(new AgentEventPayload.DevelopmentResult(false, Optional.of("Which approach?")));
        assertThat(inline(AgentEventPayload.Kind.DEVELOPMENT_RESULT, """
                {"readyForDelivery":true,"message":null,"learningSummary":{"purpose":"Explain the change",
                 "commits":[{"sha":"%s","title":"Commit title","summary":"What the commit does"}],
                 "combinedResult":null,"evidence":"","limitations":[]}}
                """.formatted("a".repeat(40)))).isEqualTo(new AgentEventPayload.DevelopmentResult(true, Optional.empty()));
        // Only that key is tolerated; the outbox still refuses a payload it does not know.
        assertThatThrownBy(() -> inline(AgentEventPayload.Kind.DEVELOPMENT_RESULT, "{\"readyForDelivery\":true,\"message\":null,\"unknown\":null}"))
                .isInstanceOf(AgentStorageException.class);
    }

    @Test
    void decodesRowsStoredBeforeWorkingDirectoryDurationAndActionsWereCarried()
    {
        AgentEventPayload.CommandActivity command = (AgentEventPayload.CommandActivity) inline(
                AgentEventPayload.Kind.COMMAND,
                "{\"state\":\"COMPLETED\",\"argv\":[\"rg TODO\"],\"output\":\"ok\",\"exitCode\":0,\"truncated\":false}");
        assertThat(command.cwd()).isEmpty();
        assertThat(command.durationMs()).isEmpty();
        assertThat(command.actions()).isEmpty();

        AgentEventPayload.ToolActivity tool = (AgentEventPayload.ToolActivity) inline(
                AgentEventPayload.Kind.TOOL,
                "{\"name\":\"docs/lookup\",\"state\":\"COMPLETED\",\"summary\":\"docs/lookup\"}");
        assertThat(tool.durationMs()).isEmpty();
    }

    private static AgentEventPayload inline(AgentEventPayload.Kind kind, String json)
    {
        AgentEventOutboxPayload payload = AgentEventOutboxEntity.decodePayload(kind, false, json);
        assertThat(payload).isInstanceOf(AgentEventOutboxPayload.Inline.class);
        return ((AgentEventOutboxPayload.Inline) payload).payload();
    }
}
