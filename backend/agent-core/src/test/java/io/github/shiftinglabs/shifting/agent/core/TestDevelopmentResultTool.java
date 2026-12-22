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
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultBridge;
import io.github.shiftinglabs.shifting.agent.spi.ReviewThreadReply;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestDevelopmentResultTool
{
    private final ObjectMapper json = new ObjectMapper();
    private final DevelopmentResultBridge bridge = new DevelopmentResultBridge("turn-1", DevelopmentResultBridge.INSTRUCTION, false, Optional.empty());

    @Test
    void reportsRoundTripWithoutChangingReadiness()
            throws Exception
    {
        for (boolean ready : ImmutableList.of(false, true)) {
            var report = DevelopmentResultTool.parse(json.readTree("""
                    {"readyForDelivery":%s,"message":"Development result"}
                    """.formatted(ready)));
            assertThat(report.readyForDelivery()).isEqualTo(ready);
            assertThat(report.message()).contains("Development result");
            assertThat(DevelopmentResultTool.readReceipt(DevelopmentResultTool.receipt("turn-1", report), "turn-1")).contains(report);
            // A receipt from another turn is no report for this one.
            assertThat(DevelopmentResultTool.readReceipt(DevelopmentResultTool.receipt("turn-1", report), "turn-2")).isEmpty();
        }
        assertThat(DevelopmentResultTool.parse(json.readTree("{\"readyForDelivery\":false}")).message()).isEmpty();
    }

    @Test
    void anOpenDecisionIsAskedAsItsOwnQuestion()
            throws Exception
    {
        var report = DevelopmentResultTool.parse(json.readTree("""
                {"readyForDelivery":false,"message":"Two callers still read the old setting name.",
                 "question":{"text":"Keep the old setting name?","options":["Keep it","Remove it"]}}
                """), bridge);
        assertThat(report.question()).hasValue(new DevelopmentQuestion("Keep the old setting name?", ImmutableList.of("Keep it", "Remove it")));
        assertThat(DevelopmentResultTool.readReceipt(DevelopmentResultTool.receipt("turn-1", report), "turn-1")).contains(report);
        assertThat(DevelopmentResultTool.parse(json.readTree("{\"readyForDelivery\":false,\"question\":{\"text\":\"Which name?\"}}")).question())
                .hasValueSatisfying(question -> assertThat(question.options()).isEmpty());
        assertThat(json.valueToTree(DevelopmentResultTool.schema(bridge)).at("/properties/question/required")).isEqualTo(json.readTree("[\"text\"]"));

        for (String question : ImmutableList.of("{\"options\":[\"Yes\"]}", "{\"text\":\" \"}", "{\"text\":\"Go?\",\"options\":[\"a\",\"b\",\"c\",\"d\"]}",
                "{\"text\":\"Go?\",\"options\":[1]}", "{\"text\":\"Go?\",\"why\":\"x\"}", "{\"text\":\"%s\"}".formatted("x".repeat(DevelopmentQuestion.MAXIMUM_TEXT_LENGTH + 1)))) {
            assertThatThrownBy(() -> DevelopmentResultTool.parse(json.readTree("{\"readyForDelivery\":false,\"question\":" + question + "}")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
        // A ready turn waits on nothing.
        assertThatThrownBy(() -> DevelopmentResultTool.parse(json.readTree("{\"readyForDelivery\":true,\"question\":{\"text\":\"Push it?\"}}")))
                .hasMessage("a ready report has no open question");
    }

    @Test
    void reviewRepliesAreAcceptedOnlyWhileReviewFixIsOn()
            throws Exception
    {
        DevelopmentResultBridge reviewFix = new DevelopmentResultBridge("turn-1", bridge.instruction(), true, Optional.empty());
        var input = json.readTree("""
                {"readyForDelivery":true,"reviewReplies":[
                  {"commentId":42,"body":"Renamed it","fixed":true},{"commentId":43,"body":"Kept the name: it is public API.","fixed":false}]}
                """);
        var report = DevelopmentResultTool.parse(input, reviewFix);
        assertThat(report.reviewReplies()).containsExactly(
                new ReviewThreadReply(42, "Renamed it", true), new ReviewThreadReply(43, "Kept the name: it is public API.", false));
        assertThatThrownBy(() -> DevelopmentResultTool.parse(input, bridge)).hasMessageContaining("only accepted while Auto-Review fix is on");

        assertThat(DevelopmentResultTool.readReceipt(DevelopmentResultTool.receipt("turn-1", report), "turn-1")).contains(report);
        assertThat(DevelopmentResultTool.receipt("turn-1", DevelopmentResultTool.parse(json.readTree("{\"readyForDelivery\":true}")))).doesNotContain("reviewReplies");

        assertThat(DevelopmentResultTool.schema(bridge).toString()).doesNotContain("reviewReplies");
        var replySchema = json.valueToTree(DevelopmentResultTool.schema(reviewFix)).at("/properties/reviewReplies/items");
        assertThat(replySchema.path("required")).isEqualTo(json.readTree("[\"commentId\",\"body\",\"fixed\"]"));
        for (String reply : ImmutableList.of("{\"commentId\":\"42\",\"body\":\"x\",\"fixed\":true}", "{\"commentId\":42,\"body\":\"x\"}",
                "{\"commentId\":42,\"body\":\"x\",\"fixed\":true,\"resolve\":true}", "{\"commentId\":0,\"body\":\"x\",\"fixed\":true}")) {
            assertThatThrownBy(() -> DevelopmentResultTool.parse(json.readTree("{\"readyForDelivery\":true,\"reviewReplies\":[" + reply + "]}"), reviewFix))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aLongReviewReplyIsSentBackButAStoredOneStillReads()
            throws Exception
    {
        DevelopmentResultBridge reviewFix = new DevelopmentResultBridge("turn-1", bridge.instruction(), true, Optional.empty());
        String report = "{\"readyForDelivery\":true,\"reviewReplies\":[{\"commentId\":42,\"body\":\"" + "word ".repeat(30) + "\",\"fixed\":true}]}";
        assertThatThrownBy(() -> DevelopmentResultTool.parse(json.readTree(report), reviewFix))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("comment 42").hasMessageContaining("30 words");
        assertThat(DevelopmentResultTool.readReceipt("{\"turnId\":\"turn-1\",\"report\":" + report + "}", "turn-1")).isPresent();
    }

    @Test
    void reportsCannotSetDeliveryPolicy()
            throws Exception
    {
        for (String value : ImmutableList.of("local_changes", "commits", "draft", "ci")) {
            String report = """
                    {"readyForDelivery":true,"stopAfter":"%s"}
                    """.formatted(value);
            assertThatThrownBy(() -> DevelopmentResultTool.parse(json.readTree(report)))
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessage("unknown argument: stopAfter");
            assertThat(DevelopmentResultTool.readReceipt("{\"turnId\":\"turn-1\",\"report\":" + report + "}", "turn-1")).isEmpty();
        }
    }

    @Test
    void malformedReceiptsNeverBecomeReady()
            throws Exception
    {
        for (String text : ImmutableList.of("", "null", "{}", "true", "broken", "{\"turnId\":\"turn-1\",\"report\":{}}",
                "{\"turnId\":\"turn-1\",\"report\":{\"readyForDelivery\":\"true\"}}")) {
            assertThat(DevelopmentResultTool.readReceipt(text, "turn-1")).isEmpty();
        }
        assertThatThrownBy(() -> DevelopmentResultTool.parse(json.readTree("{\"readyForDelivery\":true,\"message\":\" \"}")))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
