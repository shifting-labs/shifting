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

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentLearningCommit;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentLearningSummary;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentQuestion;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultBridge;
import io.github.shiftinglabs.shifting.agent.spi.DevelopmentResultReport;
import io.github.shiftinglabs.shifting.agent.spi.ReviewThreadReply;
import io.github.shiftinglabs.shifting.agent.spi.ToolSchemas;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static com.google.common.base.Preconditions.checkArgument;

/**
 * The development report tool's strict input and its receipt. The tool returns the receipt, and Shifting
 * records the report only when the root agent's own live call of the current turn completed with it.
 */
public final class DevelopmentResultTool
{
    private static final ObjectMapper MAPPER = new ObjectMapper().registerModule(new Jdk8Module()).setSerializationInclusion(JsonInclude.Include.NON_ABSENT);
    private static final Set<String> ARGUMENTS = ImmutableSet.of("readyForDelivery", "message", "learningSummary", "reviewReplies", "question");
    private static final Set<String> REPLY_FIELDS = ImmutableSet.of("commentId", "body", "fixed");
    private static final Set<String> SUMMARY_FIELDS = ImmutableSet.of("purpose", "commits");
    private static final Set<String> QUESTION_FIELDS = ImmutableSet.of("text", "options");
    private static final Set<String> COMMIT_FIELDS = ImmutableSet.of("sha", "title", "summary");
    private static final int MAXIMUM_RECEIPT_LENGTH = 512_000;

    private DevelopmentResultTool() {}

    public static DevelopmentResultReport parse(JsonNode arguments)
    {
        object(arguments, ARGUMENTS);
        checkArgument(arguments.path("readyForDelivery").isBoolean(), "readyForDelivery must be a boolean");
        return new DevelopmentResultReport(arguments.get("readyForDelivery").booleanValue(), text(arguments, "message"),
                arguments.has("learningSummary") ? Optional.of(summary(arguments.get("learningSummary"))) : Optional.empty(),
                arguments.has("reviewReplies") ? replies(arguments.get("reviewReplies")) : ImmutableList.of(),
                arguments.has("question") ? Optional.of(question(arguments.get("question"))) : Optional.empty());
    }

    public static DevelopmentResultReport parse(JsonNode arguments, DevelopmentResultBridge bridge)
    {
        DevelopmentResultReport report = parse(arguments);
        checkAllowed(bridge, report);
        return report;
    }

    public static Map<String, Object> schema(DevelopmentResultBridge bridge)
    {
        ImmutableMap.Builder<String, Object> properties = ImmutableMap.<String, Object>builder()
                .put("readyForDelivery", ImmutableMap.of("type", "boolean"))
                .put("message", string(DevelopmentResultReport.MAXIMUM_MESSAGE_LENGTH))
                .put("question", ImmutableMap.of(
                        "type", "object",
                        "properties", ImmutableMap.of(
                                "text", string(DevelopmentQuestion.MAXIMUM_TEXT_LENGTH),
                                "options", ImmutableMap.of("type", "array", "maxItems", DevelopmentQuestion.MAXIMUM_OPTIONS,
                                        "items", string(DevelopmentQuestion.MAXIMUM_OPTION_LENGTH))),
                        "required", ImmutableList.of("text"), "additionalProperties", false,
                        "description", "Only with readyForDelivery=false: the one decision left open when the turn ends, as the user reads it alone "
                                + "in Shifting's Assistant, not in the task; it is not the question card. "
                                + "text is a direct question in plain words, such as Keep the old setting name working for one more release?, "
                                + "with no commit hash, file path, or tool name. options are short answers to click, your recommendation first, such as Keep it and Remove it; "
                                + "omit them when the answer needs the user's own words."));
        if (bridge.learningSummaryAllowed()) {
            properties.put("learningSummary", ImmutableMap.of(
                    "type", "object",
                    "properties", ImmutableMap.of(
                            "purpose", string(DevelopmentLearningSummary.MAXIMUM_PURPOSE_LENGTH),
                            "commits", ImmutableMap.of("type", "array", "maxItems", DevelopmentLearningSummary.MAXIMUM_COMMITS,
                                    "items", ToolSchemas.object(ImmutableMap.of(
                                            "sha", ImmutableMap.of("type", "string", "pattern", "^(?:[0-9a-fA-F]{40}|[0-9a-fA-F]{64})$"),
                                            "title", string(DevelopmentLearningCommit.MAXIMUM_TITLE_LENGTH),
                                            "summary", string(DevelopmentLearningCommit.MAXIMUM_SUMMARY_LENGTH)), "sha", "title", "summary"))),
                    "required", ImmutableList.of("purpose", "commits"), "additionalProperties", false,
                    "description", "Explain the task's intention and each actual commit's design and implementation; at most 64000 total text characters."));
        }
        if (bridge.reviewRepliesAllowed()) {
            properties.put("reviewReplies", ImmutableMap.of(
                    "type", "array", "maxItems", DevelopmentResultReport.MAXIMUM_REVIEW_REPLIES,
                    "items", ImmutableMap.of("type", "object", "properties", ImmutableMap.of(
                                    "commentId", ImmutableMap.of("type", "integer", "minimum", 1),
                                    "body", string(ReviewThreadReply.MAXIMUM_BODY_LENGTH),
                                    "fixed", ImmutableMap.of("type", "boolean")),
                            "required", ImmutableList.of("commentId", "body", "fixed"), "additionalProperties", false),
                    "description", "One reply per review comment this turn was asked to fix; Shifting posts them after the fix is pushed."));
        }
        return ToolSchemas.object(properties.buildOrThrow(), "readyForDelivery");
    }

    public static String receipt(String turnId, DevelopmentResultReport report)
    {
        var result = MAPPER.createObjectNode().put("turnId", turnId);
        ObjectNode reported = MAPPER.valueToTree(report);
        if (reported.get("learningSummary") instanceof ObjectNode summary) {
            summary.retain(SUMMARY_FIELDS);
        }
        if (report.reviewReplies().isEmpty()) {
            reported.remove("reviewReplies");
        }
        result.set("report", reported);
        return result.toString();
    }

    /** The report a receipt for {@code turnId} carries; any other text is no report. */
    public static Optional<DevelopmentResultReport> readReceipt(String text, String turnId)
    {
        if (text.length() > MAXIMUM_RECEIPT_LENGTH) {
            return Optional.empty();
        }
        try {
            JsonNode receipt = MAPPER.readTree(text);
            if (receipt == null || !receipt.isObject() || receipt.size() != 2
                    || !receipt.path("turnId").isTextual() || !receipt.path("turnId").textValue().equals(turnId) || !receipt.has("report")) {
                return Optional.empty();
            }
            return Optional.of(parse(receipt.get("report")));
        }
        catch (JsonProcessingException | IllegalArgumentException failure) {
            return Optional.empty();
        }
    }

    private static DevelopmentLearningSummary summary(JsonNode value)
    {
        object(value, SUMMARY_FIELDS);
        JsonNode commits = value.path("commits");
        checkArgument(commits.isArray() && commits.size() <= DevelopmentLearningSummary.MAXIMUM_COMMITS, "commits must be a bounded array");
        ImmutableList.Builder<DevelopmentLearningCommit> explanations = ImmutableList.builder();
        commits.forEach(commit -> {
            object(commit, COMMIT_FIELDS);
            explanations.add(new DevelopmentLearningCommit(requiredText(commit, "sha"), requiredText(commit, "title"), requiredText(commit, "summary")));
        });
        return new DevelopmentLearningSummary(requiredText(value, "purpose"), explanations.build(), Optional.empty(), "", ImmutableList.of());
    }

    private static DevelopmentQuestion question(JsonNode value)
    {
        object(value, QUESTION_FIELDS);
        JsonNode options = value.path("options");
        checkArgument(options.isMissingNode() || options.isArray(), "options must be an array");
        ImmutableList.Builder<String> answers = ImmutableList.builder();
        options.forEach(option -> {
            checkArgument(option.isTextual(), "each option must be a string");
            answers.add(option.textValue());
        });
        return new DevelopmentQuestion(requiredText(value, "text"), answers.build());
    }

    private static void checkAllowed(DevelopmentResultBridge bridge, DevelopmentResultReport report)
    {
        checkArgument(bridge.learningSummaryAllowed() || report.learningSummary().isEmpty(), "learningSummary is only accepted during summary refinement");
        checkArgument(bridge.reviewRepliesAllowed() || report.reviewReplies().isEmpty(), "reviewReplies are only accepted while Auto-Review fix is on");
    }

    private static List<ReviewThreadReply> replies(JsonNode value)
    {
        checkArgument(value.isArray() && value.size() <= DevelopmentResultReport.MAXIMUM_REVIEW_REPLIES, "reviewReplies must be a bounded array");
        ImmutableList.Builder<ReviewThreadReply> replies = ImmutableList.builder();
        value.forEach(reply -> {
            object(reply, REPLY_FIELDS);
            checkArgument(reply.path("commentId").canConvertToExactIntegral() && reply.path("fixed").isBoolean(), "commentId must be an integer and fixed a boolean");
            replies.add(new ReviewThreadReply(reply.get("commentId").longValue(), requiredText(reply, "body"), reply.get("fixed").booleanValue()));
        });
        return replies.build();
    }

    private static void object(JsonNode value, Set<String> fields)
    {
        checkArgument(value != null && value.isObject(), "arguments must be an object");
        value.fieldNames().forEachRemaining(name -> checkArgument(fields.contains(name), "unknown argument: %s", name));
    }

    private static Optional<String> text(JsonNode arguments, String name)
    {
        if (!arguments.has(name)) {
            return Optional.empty();
        }
        checkArgument(arguments.get(name).isTextual(), "%s must be a string", name);
        return Optional.of(arguments.get(name).textValue());
    }

    private static String requiredText(JsonNode arguments, String name)
    {
        return text(arguments, name).orElseThrow(() -> new IllegalArgumentException(name + " is required"));
    }

    private static Map<String, Object> string(int maximumLength)
    {
        return ImmutableMap.of("type", "string", "minLength", 1, "maxLength", maximumLength);
    }
}
