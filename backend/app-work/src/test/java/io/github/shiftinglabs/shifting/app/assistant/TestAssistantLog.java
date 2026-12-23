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
package io.github.shiftinglabs.shifting.app.assistant;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.shiftinglabs.codej.AgentEvent;
import io.github.shiftinglabs.codej.AgentEvent.MessageKind;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.app.assistant.AssistantLogLine.Kind;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestAssistantLog
{
    private final AssistantLog log = new AssistantLog(new ObjectMapper());

    @Test
    void aCallShowsItsArgumentsWhileItRunsAndHowItEnded()
            throws Exception
    {
        Tool reads = log.logged(Tool.withSchema("assistant_context", "Read", "{}", arguments -> {
            assertThat(log.lines()).containsExactly(new AssistantLogLine(Kind.CALLING, "assistant_context kind=lookup page=2 ref=pr:owner/repo#12"));
            return "{\"title\":\"Fix\"}";
        }).forSubagents());
        assertThat(reads.subagents()).isTrue();
        assertThat(reads.call("{\"kind\":\"lookup\",\"page\":2,\"ref\":\"pr:owner/repo#12\"}")).isEqualTo("{\"title\":\"Fix\"}");

        log.logged(Tool.withSchema("refuses", "Refuse", "{}", _ -> "{\"error\":{\"message\":\"no\"}}")).call("not json");
        assertThatThrownBy(() -> log.logged(Tool.withSchema("breaks", "Break", "{}", _ -> {
            throw new IllegalStateException("broken");
        })).call("{}")).hasMessage("broken");

        assertThat(log.lines()).containsExactly(
                new AssistantLogLine(Kind.CALLED, "assistant_context kind=lookup page=2 ref=pr:owner/repo#12"),
                new AssistantLogLine(Kind.FAILED, "refuses not json"),
                new AssistantLogLine(Kind.FAILED, "breaks"));
    }

    @Test
    void wordsGrowInTheirLineAndASubagentsStayOut()
    {
        Source child = new Source(Optional.of("child"), Optional.empty(), Optional.empty());
        log.accept(new AgentEvent.MessageDelta(Source.root(), "r", MessageKind.REASONING_SUMMARY, "Compare the tests"));
        log.accept(new AgentEvent.MessageDelta(Source.root(), "m", MessageKind.COMMENTARY, "This pull "));
        log.accept(new AgentEvent.MessageDelta(child, "c", MessageKind.COMMENTARY, "Reading"));
        log.accept(new AgentEvent.MessageDelta(Source.root(), "m", MessageKind.COMMENTARY, "request"));
        assertThat(log.lines()).containsExactly(new AssistantLogLine(Kind.THINKING, "Compare the tests"), new AssistantLogLine(Kind.WRITING, "This pull request"));

        // The whole message takes the place of its pieces.
        log.accept(new AgentEvent.Message(Source.root(), "m", MessageKind.ANSWER, "This pull request fixes statistics."));
        assertThat(log.lines()).hasSize(2).last().isEqualTo(new AssistantLogLine(Kind.WRITING, "This pull request fixes statistics."));
    }

    @Test
    void keepsTheEndOfALongAnswerAndTheLatestLines()
    {
        // The cut would land in the middle of the emoji, which is two characters.
        log.accept(new AgentEvent.Message(Source.root(), "m", MessageKind.ANSWER, "start\uD83D\uDE00" + "x".repeat(1999)));
        assertThat(log.lines()).containsExactly(new AssistantLogLine(Kind.WRITING, "x".repeat(1999)));

        for (int line = 0; line < 30; line++) {
            log.accept(new AgentEvent.Notice(Source.root(), AgentEvent.NoticeKind.RETRYING, "Retry " + line));
        }
        assertThat(log.lines()).hasSize(20).last().isEqualTo(new AssistantLogLine(Kind.NOTICE, "Retry 29"));
    }
}
