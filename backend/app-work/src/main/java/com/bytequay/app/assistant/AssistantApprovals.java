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
package com.bytequay.app.assistant;

import com.bytequay.agent.core.AgentApproval;
import com.bytequay.agent.core.AgentApprovalService;
import com.bytequay.agent.core.ApprovalDecision;
import com.bytequay.agent.core.ApprovalId;
import com.bytequay.agent.core.ResolveApprovalCommand;
import com.bytequay.agent.core.TaskId;
import com.bytequay.agent.core.store.AgentApprovalStore;
import com.bytequay.agent.spi.ProviderApprovalRequest;
import com.bytequay.core.domain.AssistantItem;
import com.bytequay.core.domain.AssistantReceipt.Fix;
import com.bytequay.core.domain.AssistantReceipt.Operation;
import com.bytequay.core.domain.UserWords;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.base.Splitter;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import com.google.common.collect.Streams;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.bytequay.agent.spi.ProviderApprovalRequest.QUESTION_TOOL;
import static com.bytequay.app.agenda.AgendaReader.clip;
import static java.util.Objects.requireNonNull;
import static java.util.stream.Collectors.joining;

/** Validates and resolves the task cards that the user's words may answer. */
final class AssistantApprovals
{
    private static final int REASON = 200;
    private static final int QUESTION = 400;
    // Match the whole message: a model-selected excerpt cannot turn a refusal or a question into consent.
    private static final Pattern APPROVAL_COMMAND = Pattern.compile("(?:please )?(allow|approve|deny|reject)(?: (?:it|this|that|(?:the|this|that) command))?"
            + "(?: once)?(?:,? please)?[.!]?");

    private final AgentApprovalStore approvals;
    private final AgentApprovalService approvalService;
    private final ObjectMapper mapper;

    AssistantApprovals(AgentApprovalStore approvals, AgentApprovalService approvalService, ObjectMapper mapper)
    {
        this.approvals = requireNonNull(approvals, "approvals is null");
        this.approvalService = requireNonNull(approvalService, "approvalService is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
    }

    /** A card is answered by words only while it waits, and only when it was asked before the message, which saw it. */
    Optional<Refusal> check(AssistantItem message, Operation operation, String ref, String decision, JsonNode answers)
    {
        Optional<AgentApproval> found = approvalId(ref).flatMap(approvals::find);
        if (found.isEmpty()) {
            return refused("That isn't on screen");
        }
        AgentApproval approval = found.orElseThrow();
        if (!approval.pending()) {
            return refused(approval.decision().orElseThrow().timedOut() ? "Expired" : "Already answered");
        }
        if (approval.request().requestedAt().isAfter(message.at())) {
            return refused("That isn't on screen");
        }
        ProviderApprovalRequest card = approval.request().providerRequest();
        boolean question = card.requestedPermissions().contains(QUESTION_TOOL);
        if (operation == Operation.ANSWER_QUESTION) {
            return question ? answersOffered(message, answers, card) : refused("Use the card's buttons: it isn't a question", Fix.BUTTONS);
        }
        if (question) {
            return refused("Pick one of the card's options", Fix.BUTTONS);
        }
        if (card.kind() != ProviderApprovalRequest.Kind.COMMAND) {
            return refused("Use the buttons: words answer only commands", Fix.BUTTONS);
        }
        if (!card.sandboxed()) {
            return refused("Use the buttons: this one runs outside the sandbox", Fix.BUTTONS);
        }
        boolean deny = decision.equals("deny");
        Matcher command = APPROVAL_COMMAND.matcher(UserWords.normal(message.text()));
        if (!command.matches() || deny != ImmutableSet.of("deny", "reject").contains(command.group(1))) {
            return refused("Use the card's buttons, or say 'allow once' or 'deny'", Fix.BUTTONS);
        }
        return card.availableDecisions().contains(deny ? ProviderApprovalRequest.Decision.DENY : ProviderApprovalRequest.Decision.ALLOW_ONCE)
                ? Optional.empty() : refused("Use the card's buttons", Fix.BUTTONS);
    }

    Resolution allowOrDeny(String ref, String decision)
    {
        ApprovalId id = approvalId(ref).orElseThrow();
        boolean allow = decision.equals("allow_once");
        ApprovalDecision decided = approvalService.resolve(new ResolveApprovalCommand(id, allow ? ApprovalDecision.Decision.ALLOW : ApprovalDecision.Decision.DENY,
                Optional.empty(), false, ImmutableMap.of()));
        return resolved(id, allow ? "Allowed once · " : "Denied · ", decided, Optional.empty());
    }

    Resolution answerQuestion(String ref, JsonNode input)
    {
        ApprovalId id = approvalId(ref).orElseThrow();
        Map<String, Offered> offered = questions(approvals.find(id).orElseThrow().request().providerRequest().detail());
        Map<String, String> answers = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> answer : input.properties()) {
            String question = question(offered, answer.getKey()).orElseThrow();
            String chosen = answer.getValue().asText("").strip();
            answers.put(question, option(offered.get(question), chosen).orElse(chosen));
        }
        ApprovalDecision decided = approvalService.resolve(new ResolveApprovalCommand(id, ApprovalDecision.Decision.ALLOW, Optional.empty(), false, answers));
        // What the task was sent, beside the words it was taken from.
        String sent = answers.entrySet().stream().map(answer -> clip(answer.getKey(), 60) + " → " + answer.getValue()).collect(joining(" · "));
        return resolved(id, "Answered · ", decided, Optional.of(clip(sent, REASON)));
    }

    private Resolution resolved(ApprovalId id, String verb, ApprovalDecision decided, Optional<String> detail)
    {
        return new Resolution(approvals.find(id).orElseThrow().request().taskId(), verb, decided, detail);
    }

    /** Each answer names a question on the card and is one of its options, or the user's own words. */
    private Optional<Refusal> answersOffered(AssistantItem message, JsonNode answers, ProviderApprovalRequest card)
    {
        Map<String, Offered> offered = questions(card.detail());
        for (Map.Entry<String, JsonNode> answer : answers.properties()) {
            Optional<String> question = question(offered, answer.getKey());
            String chosen = answer.getValue().asText("").strip();
            Optional<String> label = question.flatMap(asked -> option(offered.get(asked), chosen));
            if (question.isEmpty() || chosen.isEmpty() || !(label.isPresent() || UserWords.inMessage(message.text(), chosen))) {
                return refused("Pick one of the card's options", Fix.BUTTONS);
            }
            // An option the message turns down, such as "the metadata table" in "not the metadata table", is not the user's answer.
            if (UserWords.saysNot(message.text(), label.orElse(chosen))) {
                return refused("Your message says not to do that");
            }
        }
        return Optional.empty();
    }

    private static Optional<Refusal> refused(String reason)
    {
        return Optional.of(new Refusal(reason, Optional.empty()));
    }

    private static Optional<Refusal> refused(String reason, Fix fix)
    {
        return Optional.of(new Refusal(reason, Optional.of(fix)));
    }

    record Refusal(String reason, Optional<Fix> fix) {}

    record Resolution(TaskId taskId, String verb, ApprovalDecision decision, Optional<String> detail) {}

    /** One question's option labels, and whether it takes several. */
    private record Offered(List<String> options, boolean multiSelect) {}

    /** The card's questions; none when its input has another shape. */
    private Map<String, Offered> questions(String detail)
    {
        try {
            Map<String, Offered> questions = new LinkedHashMap<>();
            for (JsonNode question : Optional.ofNullable(mapper.readTree(detail)).map(input -> input.path("questions")).orElse(mapper.missingNode())) {
                List<String> options = Streams.stream(question.path("options")).map(option -> option.path("label").asText("")).toList();
                questions.put(question.path("question").asText(""), new Offered(options, question.path("multiSelect").asBoolean(false)));
            }
            return questions;
        }
        catch (JsonProcessingException unreadable) {
            return ImmutableMap.of();
        }
    }

    /** The card's question a call names, by its whole text or by the clipped text the read tool showed. */
    private static Optional<String> question(Map<String, Offered> offered, String named)
    {
        String asked = named.strip();
        return offered.keySet().stream().filter(question -> question.strip().equals(asked) || clip(question, QUESTION).strip().equals(asked)).findFirst();
    }

    /** The option an answer names, ignoring case; a question that takes several joins them with ", ", as the card does. */
    private static Optional<String> option(Offered offered, String chosen)
    {
        Optional<String> whole = offered.options().stream().filter(label -> label.equalsIgnoreCase(chosen)).findFirst();
        if (whole.isPresent() || !offered.multiSelect()) {
            return whole;
        }
        List<String> picked = Splitter.on(',').trimResults().omitEmptyStrings().splitToList(chosen);
        List<String> labels = picked.stream().flatMap(name -> offered.options().stream().filter(label -> label.equalsIgnoreCase(name)).findFirst().stream()).toList();
        return !labels.isEmpty() && labels.size() == picked.size() ? Optional.of(String.join(", ", labels)) : Optional.empty();
    }

    private static Optional<ApprovalId> approvalId(String ref)
    {
        try {
            return ref.startsWith("approval:") ? Optional.of(ApprovalId.valueOf(ref.substring("approval:".length()))) : Optional.empty();
        }
        catch (IllegalArgumentException notAnApproval) {
            return Optional.empty();
        }
    }
}
