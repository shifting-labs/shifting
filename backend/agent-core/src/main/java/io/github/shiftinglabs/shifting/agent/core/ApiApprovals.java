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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.Maps;
import io.github.shiftinglabs.codej.Approval;
import io.github.shiftinglabs.codej.Decision;
import io.github.shiftinglabs.codej.Question;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.shifting.agent.spi.ProviderAgentEventSource;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalDecision;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalScope;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.stream.Collectors.joining;

/**
 * Turns the agent API's approvals and questions into the requests Shifting saves and shows as cards, and their decisions back. Shifting
 * reads what its rules may allow from the request itself: a read-only GitHub command, or the hosts a command or web fetch reaches.
 */
public final class ApiApprovals
{
    private static final ObjectMapper JSON = new ObjectMapper();
    // The agent API cuts a tool's arguments here without a word.
    private static final int ARGUMENTS = 16 * 1024;
    private static final Pattern GITHUB_READ = Pattern.compile(
            "gh (?:pr (?:view|diff|checks)|issue view) [1-9][0-9]* --repo github\\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)(?: --(?:comments|json [A-Za-z][A-Za-z0-9,]*))?");

    private ApiApprovals() {}

    public static ProviderApprovalRequest request(Approval approval, Instant requestedAt)
    {
        ProviderAgentEventSource source = source(approval.source());
        // Shifting grants nothing session-wide itself; an allow is for this request.
        List<ProviderApprovalRequest.Decision> decisions = approval.choices().stream()
                .map(kind -> kind == Decision.Kind.DENY ? ProviderApprovalRequest.Decision.DENY : ProviderApprovalRequest.Decision.ALLOW_ONCE)
                .distinct()
                .sorted()
                .collect(toImmutableList());
        return switch (approval) {
            case Approval.Command command -> new ProviderApprovalRequest(ProviderApprovalRequest.Kind.COMMAND, command.reason(), command.command(), ImmutableList.of(),
                    decisions, Optional.empty(), command.sandboxed(), source, requestedAt, commandScope(command), Optional.of(command.command()));
            case Approval.FileChange change -> new ProviderApprovalRequest(ProviderApprovalRequest.Kind.FILE_CHANGE, change.reason(),
                    change.paths().stream().map(Path::toString).collect(joining("\n")), ImmutableList.of(), decisions, false, source, requestedAt);
            // Cut arguments are shown whole nowhere, so nobody can allow them.
            case Approval.ToolUse use when cut(use.arguments()) -> new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, use.reason(),
                    use.arguments() + "…\n\nThis is too long to show whole, so it can't be allowed.", ImmutableList.of(use.tool()),
                    ImmutableList.of(ProviderApprovalRequest.Decision.DENY), false, source, requestedAt);
            case Approval.ToolUse use -> new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, use.reason(), use.arguments(), ImmutableList.of(use.tool()),
                    decisions, Optional.empty(), false, source, requestedAt, webFetch(use), Optional.empty());
            case Approval.Other other -> new ProviderApprovalRequest(ProviderApprovalRequest.Kind.OTHER, other.reason(), other.detail(), ImmutableList.of(), decisions,
                    false, source, requestedAt);
        };
    }

    private static boolean cut(String arguments)
    {
        if (arguments.length() < ARGUMENTS) {
            return false;
        }
        try {
            JSON.readTree(arguments);
            return false;
        }
        catch (JsonProcessingException cut) {
            return true;
        }
    }

    /** A question as the card reads it: Claude's AskUserQuestion input, whose answers come back keyed by each question's text. */
    public static ProviderApprovalRequest question(Question question, Instant requestedAt)
    {
        return new ProviderApprovalRequest(ProviderApprovalRequest.Kind.TOOL, "Question", questions(question), ImmutableList.of(ProviderApprovalRequest.QUESTION_TOOL),
                ImmutableList.of(ProviderApprovalRequest.Decision.ALLOW_ONCE, ProviderApprovalRequest.Decision.DENY), false, source(question.source()), requestedAt);
    }

    public static Decision decision(ProviderApprovalDecision decision)
    {
        return switch (decision.decision()) {
            case ALLOW -> Decision.ALLOW_ONCE;
            case DENY -> decision.reason().map(Decision::deny).orElse(Decision.DENY);
        };
    }

    /** The answers to a question, keyed by its items' ids; empty when the user declined. */
    public static Map<String, List<String>> answers(ProviderApprovalDecision decision)
    {
        return decision.decision() == ProviderApprovalDecision.Decision.ALLOW
                ? ImmutableMap.copyOf(Maps.transformValues(decision.answers(), ImmutableList::of))
                : ImmutableMap.of();
    }

    private static ProviderAgentEventSource source(Source source)
    {
        AgentEventSource from = AgentEventAdapter.source(source);
        return new ProviderAgentEventSource(from.providerThreadId(), from.parentProviderThreadId(), from.logicalAgentPath(), Optional.empty(), Optional.empty());
    }

    private static String questions(Question question)
    {
        ArrayNode items = JSON.createArrayNode();
        for (Question.Item item : question.items()) {
            ObjectNode asked = items.addObject().put("question", item.text()).put("header", item.header()).put("multiSelect", item.multiSelect());
            ArrayNode options = asked.putArray("options");
            item.options().forEach(option -> options.addObject().put("label", option.label()).put("description", option.description()));
        }
        ObjectNode input = JSON.createObjectNode();
        input.set("questions", items);
        return input.toString();
    }

    /** A complete read-only GitHub command, or the hosts the provider says a command reaches; shell syntax and other flags inherit no rule. */
    private static Optional<ProviderApprovalScope> commandScope(Approval.Command command)
    {
        Matcher match = GITHUB_READ.matcher(command.command());
        if (match.matches()) {
            return Optional.of(new ProviderApprovalScope(ProviderApprovalScope.Operation.GITHUB_READ, ImmutableList.of("api.github.com"), Optional.of(match.group(1))));
        }
        List<String> hosts = command.hosts().stream().map(host -> host.toLowerCase(Locale.ROOT)).filter(ProviderApprovalScope::validHost).collect(toImmutableList());
        return hosts.isEmpty() || hosts.size() != command.hosts().size()
                ? Optional.empty()
                : Optional.of(new ProviderApprovalScope(ProviderApprovalScope.Operation.NETWORK_ACCESS, hosts, Optional.empty()));
    }

    /** Claude's WebFetch names its URL, whose host a rule may allow. */
    private static Optional<ProviderApprovalScope> webFetch(Approval.ToolUse use)
    {
        if (!use.tool().equals("WebFetch")) {
            return Optional.empty();
        }
        try {
            JsonNode url = JSON.readTree(use.arguments()).path("url");
            if (!url.isTextual()) {
                return Optional.empty();
            }
            URI uri = new URI(url.asText());
            String scheme = Optional.ofNullable(uri.getScheme()).orElse("").toLowerCase(Locale.ROOT);
            String host = Optional.ofNullable(uri.getHost()).orElse("").toLowerCase(Locale.ROOT);
            boolean standardPort = uri.getPort() == -1 || scheme.equals("https") && uri.getPort() == 443 || scheme.equals("http") && uri.getPort() == 80;
            if (!(scheme.equals("https") || scheme.equals("http")) || uri.getUserInfo() != null || !standardPort || !ProviderApprovalScope.validHost(host)) {
                return Optional.empty();
            }
            return Optional.of(new ProviderApprovalScope(ProviderApprovalScope.Operation.NETWORK_ACCESS, ImmutableList.of(host), Optional.empty()));
        }
        catch (JsonProcessingException | URISyntaxException unreadable) {
            return Optional.empty();
        }
    }
}
