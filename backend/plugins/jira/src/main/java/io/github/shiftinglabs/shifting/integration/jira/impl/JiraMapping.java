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
package io.github.shiftinglabs.shifting.integration.jira.impl;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.MissingNode;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.integration.jira.JiraDtos;
import io.github.shiftinglabs.shifting.integration.jira.JiraIdentifiers;
import io.github.shiftinglabs.shifting.integration.jira.JiraIssue;

import java.net.URI;
import java.net.URLEncoder;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.stream.Collectors.joining;

/** Jira wire projections. Rich text is rendered as Markdown; credentials never enter this projection. */
final class JiraMapping
{
    private static final Set<String> SEPARATE_FIELDS = ImmutableSet.of("description", "attachment", "issuelinks", "comment", "worklog");
    private static final Set<String> RESOURCE_METADATA = ImmutableSet.of("self", "iconUrl", "avatarUrls", "emailAddress");
    private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"]+");
    private static final Pattern URL_TAIL = Pattern.compile("[.,;:!?'\")\\]]+$");
    private static final Pattern PADDED = Pattern.compile("([\\s\\p{Z}]*)(.*?)([\\s\\p{Z}]*)", Pattern.DOTALL);

    // Fixed Jira shapes keep the lenient reads they replace: a missing field is empty, and a scalar of another JSON type is coerced.
    private static final ObjectMapper ROWS = JsonMapper.builder().addModule(new Jdk8Module()).disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();
    private static final IssueFields NO_FIELDS = row(MissingNode.getInstance(), IssueFields.class);
    private static final PersonRow NO_PERSON = row(MissingNode.getInstance(), PersonRow.class);

    private JiraMapping() {}

    static <T> T response(JsonNode value, Class<T> type, ObjectMapper responses)
    {
        try {
            return responses.treeToValue(value, type);
        }
        catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Invalid Jira response", failure);
        }
    }

    static JiraIssue issue(String connectionId, String cloudId, String siteUrl, JsonNode value)
    {
        return issue(connectionId, cloudId, siteUrl, value, value.path("fields").path("description"));
    }

    static JiraIssue issue(String connectionId, String cloudId, String siteUrl, JsonNode value, JsonNode description)
    {
        IssueRow row = row(value, IssueRow.class);
        IssueFields fields = row.fields();
        String key = row.key().orElse("");
        return new JiraIssue(connectionId, cloudId, row.id().orElse(""), key, siteUrl + "/browse/" + JiraIdentifiers.segment(key), fields.summary().orElse(""),
                markdown(siteUrl, description).strip(), fields.typeName(), status(fields.status()), fields.assignee().map(JiraMapping::person), fields.labels(),
                fields.priority().map(ChoiceRow::choice), fields.parent().map(parent -> new JiraDtos.Parent(parent.id().orElse(""), parent.key().orElse(""),
                        parent.fields().summary().orElse(""), nonBlank(parent.fields().issuetype().flatMap(IssueType::name)))),
                !fields.subtasks().isEmpty() || fields.issuetype().flatMap(IssueType::hierarchyLevel).orElse(0) > 0,
                false, instant(fields.updated().orElse("")), nonBlank(fields.duedate()), Optional.empty(), ImmutableList.of(), false, completedAt(fields), Optional.empty());
    }

    private static Optional<Instant> completedAt(IssueFields fields)
    {
        if (!"done".equalsIgnoreCase(status(fields.status()).category())) {
            return Optional.empty();
        }
        return nonBlank(fields.statuscategorychangedate()).or(() -> nonBlank(fields.resolutiondate())).map(JiraMapping::instant);
    }

    static JiraDtos.Person person(JsonNode value)
    {
        return person(row(value, PersonRow.class));
    }

    private static JiraDtos.Person person(PersonRow value)
    {
        Optional<String> avatarUrl = value.avatarUrls().stream().flatMap(AvatarUrls::largestFirst).flatMap(size -> nonBlank(size).stream())
                .filter(JiraMapping::isAvatarUrl).findFirst();
        return new JiraDtos.Person(value.accountId().orElse(""), value.displayName().orElse("Unknown user"), avatarUrl);
    }

    static Optional<JiraDtos.Person> reporter(JsonNode issue)
    {
        return row(issue, IssueRow.class).fields().reporter().map(JiraMapping::person);
    }

    private static boolean isAvatarUrl(String value)
    {
        try {
            URI uri = URI.create(value);
            String host = Optional.ofNullable(uri.getHost()).orElse("").toLowerCase(Locale.ROOT);
            // Images load without Jira credentials; only retain Atlassian's avatar hosts.
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getUserInfo() == null && (uri.getPort() == -1 || uri.getPort() == 443)
                    && (host.endsWith(".atlassian.net") || host.endsWith(".atl-paas.net") || host.equals("avatar-cdn.atlassian.com")
                    || host.equals("api.atlassian.com") || host.equals("secure.gravatar.com"));
        }
        catch (IllegalArgumentException ignored) {
            return false;
        }
    }

    private static JiraDtos.Status status(Optional<StatusRow> value)
    {
        return new JiraDtos.Status(value.flatMap(StatusRow::id).orElse(""), value.flatMap(StatusRow::name).orElse(""),
                value.flatMap(StatusRow::statusCategory).flatMap(StatusCategory::key).orElse(""));
    }

    /** An allowed value or issue type; custom fields shape their allowed values freely, so any node reads as a choice. */
    static JiraDtos.Choice choice(JsonNode value)
    {
        return row(value, ChoiceRow.class).choice();
    }

    static JiraDtos.RelatedIssue related(JsonNode value)
    {
        return related(row(value, IssueRow.class));
    }

    private static JiraDtos.RelatedIssue related(IssueRow value)
    {
        IssueFields fields = value.fields();
        return new JiraDtos.RelatedIssue(value.id().orElse(""), value.key().orElse(""), fields.summary().orElse(""), fields.typeName(), status(fields.status()),
                fields.priority().map(ChoiceRow::choice), fields.assignee().map(JiraMapping::person));
    }

    static List<JiraDtos.IssueLink> links(JsonNode values)
    {
        // Each link names only the other ticket, on the side that says how this ticket reads it.
        return nodes(values).stream().map(link -> row(link, LinkRow.class))
                .flatMap(link -> link.outwardIssue().map(issue -> new JiraDtos.IssueLink(link.id().orElse(""), link.relation(LinkTypeRow::outward), related(issue)))
                        .or(() -> link.inwardIssue().map(issue -> new JiraDtos.IssueLink(link.id().orElse(""), link.relation(LinkTypeRow::inward), related(issue))))
                        .stream())
                .collect(toImmutableList());
    }

    /** Field metadata, keyed by field id; the ids and allowed values of custom fields vary per site, so they stay JSON. */
    static List<JiraDtos.Field> fields(JsonNode value)
    {
        return value.properties().stream().map(entry -> {
            FieldRow field = row(entry.getValue(), FieldRow.class);
            return new JiraDtos.Field(entry.getKey(), field.name().orElse(entry.getKey()), field.required().orElse(false),
                    field.schema().flatMap(SchemaRow::type).orElse(""), field.allowedValues().stream().map(JiraMapping::choice).collect(toImmutableList()));
        }).collect(toImmutableList());
    }

    static List<JiraDtos.Transition> transitions(JsonNode value)
    {
        return nodes(value.path("transitions")).stream()
                .map(item -> {
                    TransitionRow transition = row(item, TransitionRow.class);
                    return new JiraDtos.Transition(transition.id().orElse(""), transition.name().orElse(""), status(transition.to()), fields(item.path("fields")));
                })
                .collect(toImmutableList());
    }

    static List<JiraDtos.LinkType> linkTypes(JsonNode value)
    {
        return nodes(value.path("issueLinkTypes")).stream()
                .map(item -> row(item, LinkTypeRow.class))
                .map(type -> new JiraDtos.LinkType(type.id().orElse(""), type.name().orElse(""), type.inward().orElse(""), type.outward().orElse("")))
                .collect(toImmutableList());
    }

    /** Custom fields holding a non-empty Jira document, named from an {@code expand=names} read; single-line text is a plain string, not a document. */
    static List<JiraDtos.RichTextField> richTextFields(String siteUrl, JsonNode issue)
    {
        return issue.path("fields").properties().stream()
                .filter(entry -> entry.getKey().startsWith("customfield_") && entry.getValue().path("type").asText().equals("doc"))
                .map(entry -> new JiraDtos.RichTextField(entry.getKey(), name(issue, entry.getKey()), markdown(siteUrl, entry.getValue()).strip()))
                .filter(field -> !field.body().isEmpty())
                .sorted(Comparator.comparing(JiraDtos.RichTextField::name))
                .collect(toImmutableList());
    }

    /** Custom fields holding one or more users, such as "Co-Assignee(s)". */
    static List<JiraDtos.PeopleField> peopleFields(JsonNode issue)
    {
        List<JiraDtos.PeopleField> result = new ArrayList<>();
        issue.path("fields").fields().forEachRemaining(entry -> {
            JsonNode value = entry.getValue();
            List<JsonNode> users = value.isArray() ? nodes(value) : ImmutableList.of(value);
            if (entry.getKey().startsWith("customfield_") && !users.isEmpty() && users.stream().allMatch(user -> user.hasNonNull("accountId"))) {
                result.add(new JiraDtos.PeopleField(entry.getKey(), name(issue, entry.getKey()), users.stream().map(JiraMapping::person).collect(toImmutableList())));
            }
        });
        return result.stream().sorted(Comparator.comparing(JiraDtos.PeopleField::name)).collect(toImmutableList());
    }

    /** Atlassian team fields, recognized by the schema an {@code expand=schema} read returns, since their ids differ per site. */
    static List<JiraDtos.TeamField> teamFields(JsonNode issue)
    {
        List<JiraDtos.TeamField> result = new ArrayList<>();
        issue.path("fields").fields().forEachRemaining(entry -> {
            JsonNode schema = issue.path("schema").path(entry.getKey());
            if (schema.path("type").asText().equals("team") || schema.path("custom").asText().endsWith(":atlassian-team")) {
                text(entry.getValue(), "name").or(() -> text(entry.getValue(), "title"))
                        .ifPresent(team -> result.add(new JiraDtos.TeamField(entry.getKey(), name(issue, entry.getKey()), team)));
            }
        });
        return result.stream().sorted(Comparator.comparing(JiraDtos.TeamField::name)).collect(toImmutableList());
    }

    private static String name(JsonNode issue, String fieldId)
    {
        return issue.path("names").path(fieldId).asText(fieldId);
    }

    static List<JiraDtos.Attachment> attachments(JsonNode issue)
    {
        return nodes(issue.path("fields").path("attachment")).stream().map(item -> row(item, JiraDtos.Attachment.class)).collect(toImmutableList());
    }

    /** Both the keys and the value shapes of site-defined fields vary by site. */
    static List<JiraDtos.FieldValue> fieldValues(String siteUrl, JsonNode issue)
    {
        return issue.path("fields").properties().stream()
                .filter(entry -> !SEPARATE_FIELDS.contains(entry.getKey()))
                .map(entry -> new JiraDtos.FieldValue(entry.getKey(), name(issue, entry.getKey()), fieldValue(siteUrl, entry.getValue())))
                .filter(field -> !field.value().isBlank())
                .sorted(Comparator.comparing(JiraDtos.FieldValue::name).thenComparing(JiraDtos.FieldValue::id))
                .collect(toImmutableList());
    }

    private static String fieldValue(String siteUrl, JsonNode value)
    {
        if (value.isArray()) {
            return nodes(value).stream().map(item -> fieldValue(siteUrl, item)).filter(item -> !item.isBlank()).collect(joining(", "));
        }
        if (!value.isObject()) {
            return value.asText("");
        }
        if (value.path("type").asText().equals("doc")) {
            return markdown(siteUrl, value).strip();
        }
        if (value.hasNonNull("key") && value.has("fields")) {
            JiraDtos.RelatedIssue ticket = related(value);
            return (ticket.key() + " " + ticket.title()).strip();
        }
        Optional<String> label = text(value, "displayName").or(() -> text(value, "value")).or(() -> text(value, "name")).or(() -> text(value, "title"));
        if (label.isPresent()) {
            return label.orElseThrow() + optional(value.path("child")).map(child -> " / " + fieldValue(siteUrl, child)).orElse("");
        }
        return value.properties().stream().filter(entry -> !RESOURCE_METADATA.contains(entry.getKey()) && !entry.getValue().isNull())
                .map(entry -> entry.getKey() + "=" + fieldValue(siteUrl, entry.getValue())).collect(joining(", "));
    }

    static JiraDtos.Comment comment(String siteUrl, Optional<String> accountId, JsonNode value)
    {
        CommentRow comment = row(value, CommentRow.class);
        boolean mine = mine(accountId, comment);
        return new JiraDtos.Comment(comment.id().orElse(""), nonBlank(comment.parentId()), person(comment.author().orElse(NO_PERSON)),
                markdown(siteUrl, value.path("body")).strip(), comment.created().orElse(""), comment.updated().orElse(""), mine,
                mine ? editableText(value) : Optional.empty());
    }

    static boolean mine(Optional<String> accountId, JsonNode comment)
    {
        return mine(accountId, row(comment, CommentRow.class));
    }

    private static boolean mine(Optional<String> accountId, CommentRow comment)
    {
        return accountId.isPresent() && accountId.equals(comment.author().flatMap(PersonRow::accountId).filter(item -> !item.isBlank()));
    }

    /** The comment as composer text, only when saving that text back cannot drop formatting, links, a mention or a visibility restriction. */
    static Optional<String> editableText(JsonNode comment)
    {
        JsonNode body = comment.path("body");
        if (optional(comment.path("visibility")).isPresent() || !body.path("type").asText().equals("doc")) {
            return Optional.empty();
        }
        Map<String, String> mentions = new HashMap<>();
        List<String> lines = new ArrayList<>();
        for (JsonNode paragraph : nodes(body.path("content"))) {
            if (!paragraph.path("type").asText().equals("paragraph") || !nodes(paragraph.path("marks")).isEmpty()) {
                return Optional.empty();
            }
            StringBuilder line = new StringBuilder();
            List<JsonNode> inlines = nodes(paragraph.path("content"));
            for (int index = 0; index < inlines.size(); index++) {
                JsonNode inline = inlines.get(index);
                String type = inline.path("type").asText();
                Optional<String> name = text(inline.path("attrs"), "text");
                Optional<String> id = text(inline.path("attrs"), "id");
                Optional<String> url = text(inline.path("attrs"), "url");
                // Text glued to the link's end would become part of it when saved back.
                boolean gluedAfter = index + 1 < inlines.size() && inlines.get(index + 1).path("type").asText().equals("text")
                        && !inlines.get(index + 1).path("text").asText().matches("(?s)\\s.*");
                // Mentions come back by name, so a name two people share cannot round-trip.
                if (type.equals("text") && nodes(inline.path("marks")).isEmpty()) {
                    line.append(inline.path("text").asText());
                }
                else if (type.equals("mention") && name.isPresent() && id.isPresent() && mentions.computeIfAbsent(name.get(), ignored -> id.get()).equals(id.get())) {
                    line.append(name.get());
                }
                else if (type.equals("inlineCard") && url.isPresent() && URL.matcher(url.get()).matches() && webLink(url.get()).equals(url) && !gluedAfter) {
                    line.append(url.get());
                }
                else {
                    return Optional.empty();
                }
            }
            if (line.indexOf("\n") >= 0 || line.indexOf("\r") >= 0) {
                return Optional.empty();
            }
            lines.add(line.toString());
        }
        return Optional.of(String.join("\n", lines));
    }

    static Map<String, String> mentions(JsonNode comment)
    {
        return nodes(comment.path("body").path("content")).stream().flatMap(paragraph -> nodes(paragraph.path("content")).stream())
                .filter(inline -> inline.path("type").asText().equals("mention"))
                .collect(toImmutableMap(inline -> inline.path("attrs").path("text").asText(), inline -> inline.path("attrs").path("id").asText(), (first, second) -> first));
    }

    static Optional<String> text(JsonNode value, String field)
    {
        return optional(value.path(field)).map(JsonNode::asText).filter(item -> !item.isBlank());
    }

    private static Optional<String> nonBlank(Optional<String> value)
    {
        return value.filter(item -> !item.isBlank());
    }

    /** A missing or non-object node reads as a row with nothing in it, as the field-by-field reads this replaced did. */
    static <T> T row(JsonNode value, Class<T> type)
    {
        try {
            return ROWS.treeToValue(value.isObject() ? value : ROWS.createObjectNode(), type);
        }
        catch (JsonProcessingException failure) {
            throw new IllegalArgumentException("Invalid Jira response", failure);
        }
    }

    static List<JsonNode> nodes(JsonNode value)
    {
        return value.isArray() ? StreamSupport.stream(value.spliterator(), false).collect(toImmutableList()) : ImmutableList.of();
    }

    private static Optional<JsonNode> optional(JsonNode value)
    {
        return value.isMissingNode() || value.isNull() ? Optional.empty() : Optional.of(value);
    }

    static Instant instant(String value)
    {
        try {
            return Instant.parse(value);
        }
        catch (DateTimeParseException ignored) {
            return OffsetDateTime.parse(value, DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSZ")).toInstant();
        }
    }

    static Map<String, Object> document(String value)
    {
        return document(value, ImmutableMap.of());
    }

    /** Each line becomes a paragraph; a name the edited comment already mentioned becomes that mention again. */
    static Map<String, Object> document(String value, Map<String, String> mentions)
    {
        // Longest first, so "@Ann Lee" is not cut short at "@Ann".
        String names = mentions.keySet().stream().sorted(Comparator.comparingInt(String::length).reversed()).map(Pattern::quote).collect(joining("|"));
        Pattern pattern = Pattern.compile(names.isEmpty() ? "(?!)" : names);
        List<Map<String, Object>> content = value.lines().map(line -> ImmutableMap.<String, Object>of("type", "paragraph", "content", inline(line, pattern, mentions)))
                .collect(toImmutableList());
        return ImmutableMap.of("version", 1, "type", "doc", "content", content);
    }

    private static List<Map<String, Object>> inline(String line, Pattern names, Map<String, String> mentions)
    {
        ImmutableList.Builder<Map<String, Object>> content = ImmutableList.builder();
        Matcher matcher = names.matcher(line);
        int start = 0;
        while (matcher.find()) {
            content.addAll(textNode(line.substring(start, matcher.start())));
            content.add(ImmutableMap.of("type", "mention", "attrs", ImmutableMap.of("id", mentions.get(matcher.group()), "text", matcher.group())));
            start = matcher.end();
        }
        return content.addAll(textNode(line.substring(start))).build();
    }

    /** Bare web addresses become smart links, as Jira's own editor posts them. */
    private static List<Map<String, Object>> textNode(String text)
    {
        ImmutableList.Builder<Map<String, Object>> content = ImmutableList.builder();
        Matcher matcher = URL.matcher(text);
        int start = 0;
        while (matcher.find()) {
            Optional<String> url = webLink(matcher.group());
            if (url.isPresent()) {
                content.addAll(plainText(text.substring(start, matcher.start())));
                content.add(ImmutableMap.of("type", "inlineCard", "attrs", ImmutableMap.of("url", url.get())));
                start = matcher.start() + url.get().length();
            }
        }
        return content.addAll(plainText(text.substring(start))).build();
    }

    private static List<Map<String, Object>> plainText(String text)
    {
        return text.isEmpty() ? ImmutableList.of() : ImmutableList.of(ImmutableMap.of("type", "text", "text", text));
    }

    /** The address without trailing sentence punctuation, when it names a web host. */
    private static Optional<String> webLink(String candidate)
    {
        String url = URL_TAIL.matcher(candidate).replaceFirst("");
        try {
            URI uri = URI.create(url);
            return uri.getHost() == null || uri.getUserInfo() != null ? Optional.empty() : Optional.of(url);
        }
        catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }

    static String markdown(String siteUrl, JsonNode node)
    {
        if (node.isTextual()) {
            return escape(node.asText());
        }
        return switch (node.path("type").asText()) {
            case "text" -> markedText(node);
            case "paragraph" -> markdownChildren(siteUrl, node).stripTrailing() + "\n\n";
            case "heading" -> "#".repeat(Math.clamp(node.path("attrs").path("level").asInt(1), 1, 6)) + " " + markdownChildren(siteUrl, node).strip() + "\n\n";
            case "blockquote" -> "> " + markdownChildren(siteUrl, node).strip().replace("\n", "\n> ") + "\n\n";
            case "bulletList", "orderedList" -> list(siteUrl, node);
            case "hardBreak" -> "\n";
            case "rule" -> "\n---\n";
            case "codeBlock" -> codeBlock(node);
            case "mention" -> mention(siteUrl, node.path("attrs"));
            case "emoji" -> node.path("attrs").path("shortName").asText();
            case "inlineCard", "blockCard" -> link(escape(node.path("attrs").path("url").asText()), node.path("attrs").path("url").asText());
            case "table" -> table(siteUrl, node);
            case "media", "mediaSingle", "mediaGroup" -> "[Attachment: open in Jira]";
            default -> markdownChildren(siteUrl, node);
        };
    }

    private static String markdownChildren(String siteUrl, JsonNode node)
    {
        return nodes(node.path("content")).stream().map(child -> markdown(siteUrl, child)).collect(joining());
    }

    private static String mention(String siteUrl, JsonNode attrs)
    {
        String name = text(attrs, "text").orElse("@user").strip();
        String label = escape(name.startsWith("@") ? name : "@" + name);
        return text(attrs, "id").map(id -> link(label, siteUrl + "/jira/people/" + URLEncoder.encode(id, UTF_8).replace("+", "%20"))).orElse(label);
    }

    private static String markedText(JsonNode node)
    {
        String value = node.path("text").asText();
        List<JsonNode> marks = nodes(node.path("marks"));
        String text = escape(value);
        if (marks.stream().anyMatch(mark -> mark.path("type").asText().equals("code"))) {
            String fence = backticks(value, 1);
            String padding = value.startsWith("`") || value.endsWith("`") || (value.startsWith(" ") && value.endsWith(" ") && !value.isBlank()) ? " " : "";
            text = fence + padding + value + padding + fence;
        }
        if (marks.stream().anyMatch(mark -> mark.path("type").asText().equals("strong"))) {
            text = emphasis(text, "**");
        }
        if (marks.stream().anyMatch(mark -> mark.path("type").asText().equals("em"))) {
            text = emphasis(text, "_");
        }
        for (JsonNode mark : marks) {
            if (mark.path("type").asText().equals("link")) {
                text = link(text, mark.path("attrs").path("href").asText());
            }
        }
        return text;
    }

    private static String emphasis(String text, String delimiter)
    {
        // A delimiter that touches whitespace is literal in Markdown, so Jira's "italic " becomes "_italic_ ".
        Matcher parts = PADDED.matcher(text);
        return !parts.matches() || parts.group(2).isEmpty() ? text : parts.group(1) + delimiter + parts.group(2) + delimiter + parts.group(3);
    }

    private static String link(String text, String href)
    {
        try {
            URI uri = URI.create(href);
            if (("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) && uri.getHost() != null && uri.getUserInfo() == null) {
                return "[" + text + "](" + uri.toASCIIString().replace("(", "%28").replace(")", "%29") + ")";
            }
        }
        catch (IllegalArgumentException ignored) {
            // Malformed links remain readable text.
        }
        return text;
    }

    private static String table(String siteUrl, JsonNode node)
    {
        List<JsonNode> rows = nodes(node.path("content"));
        if (rows.isEmpty()) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        for (int index = 0; index < rows.size(); index++) {
            List<JsonNode> cells = nodes(rows.get(index).path("content"));
            // ponytail: GFM cells flatten block layout; use a rich-text renderer if merged or multi-block cells need fidelity.
            result.append(cells.stream().map(cell -> markdown(siteUrl, cell))
                    .map(cell -> cell.strip().replaceAll("\\s*\\R\\s*", " ").replace("|", "\\|"))
                    .collect(joining(" | ", "| ", " |\n")));
            if (index == 0) {
                result.append("| ").append("--- | ".repeat(cells.size()).stripTrailing()).append('\n');
            }
        }
        return result + "\n";
    }

    private static String list(String siteUrl, JsonNode node)
    {
        boolean ordered = node.path("type").asText().equals("orderedList");
        int number = Math.max(1, node.path("attrs").path("order").asInt(1));
        StringBuilder result = new StringBuilder();
        for (JsonNode item : nodes(node.path("content"))) {
            String prefix = ordered ? number++ + ". " : "- ";
            result.append(prefix).append(markdown(siteUrl, item).strip().replace("\n", "\n" + " ".repeat(prefix.length()))).append('\n');
        }
        return result + "\n";
    }

    private static String codeBlock(JsonNode node)
    {
        String value = raw(node);
        String fence = backticks(value, 3);
        String language = node.path("attrs").path("language").asText();
        return fence + (language.matches("[\\w+-]+") ? language : "") + "\n" + value + "\n" + fence + "\n\n";
    }

    private static String backticks(String value, int minimum)
    {
        int longest = Pattern.compile("`+").matcher(value).results().mapToInt(match -> match.group().length()).max().orElse(0);
        return "`".repeat(Math.max(minimum, longest + 1));
    }

    private static String raw(JsonNode node)
    {
        return node.path("type").asText().equals("text") ? node.path("text").asText() : nodes(node.path("content")).stream().map(JiraMapping::raw).collect(joining());
    }

    private static String escape(String value)
    {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replaceAll("([\\\\`*_\\[\\]#!+().~-])", "\\\\$1");
    }

    private record IssueRow(Optional<String> id, Optional<String> key, @JsonProperty("fields") Optional<IssueFields> fieldValues)
    {
        IssueFields fields()
        {
            return fieldValues.orElse(NO_FIELDS);
        }
    }

    /** The fields this projection reads; an issue, its parent and a related ticket each carry a subset. */
    private record IssueFields(
            Optional<String> summary,
            Optional<IssueType> issuetype,
            Optional<StatusRow> status,
            Optional<PersonRow> assignee,
            Optional<PersonRow> reporter,
            List<String> labels,
            Optional<ChoiceRow> priority,
            Optional<IssueRow> parent,
            List<IssueRow> subtasks,
            Optional<String> updated,
            Optional<String> duedate,
            Optional<String> statuscategorychangedate,
            Optional<String> resolutiondate)
    {
        private IssueFields
        {
            labels = Optional.ofNullable(labels).map(ImmutableList::copyOf).orElse(ImmutableList.of());
            subtasks = Optional.ofNullable(subtasks).map(ImmutableList::copyOf).orElse(ImmutableList.of());
        }

        String typeName()
        {
            return issuetype.flatMap(IssueType::name).orElse("");
        }
    }

    private record IssueType(Optional<String> name, Optional<Integer> hierarchyLevel) {}

    private record StatusRow(Optional<String> id, Optional<String> name, Optional<StatusCategory> statusCategory) {}

    private record StatusCategory(Optional<String> key) {}

    private record PersonRow(Optional<String> accountId, Optional<String> displayName, Optional<AvatarUrls> avatarUrls) {}

    private record AvatarUrls(
            @JsonProperty("48x48") Optional<String> large,
            @JsonProperty("32x32") Optional<String> medium,
            @JsonProperty("24x24") Optional<String> small,
            @JsonProperty("16x16") Optional<String> tiny)
    {
        Stream<Optional<String>> largestFirst()
        {
            return Stream.of(large, medium, small, tiny);
        }
    }

    private record ChoiceRow(Optional<String> id, Optional<String> name, Optional<String> value)
    {
        JiraDtos.Choice choice()
        {
            return new JiraDtos.Choice(id.orElse(""), name.orElse(value.orElse("")));
        }
    }

    private record LinkRow(Optional<String> id, Optional<LinkTypeRow> type, Optional<IssueRow> outwardIssue, Optional<IssueRow> inwardIssue)
    {
        String relation(Function<LinkTypeRow, Optional<String>> side)
        {
            return type.flatMap(side).orElse("");
        }
    }

    private record LinkTypeRow(Optional<String> id, Optional<String> name, Optional<String> inward, Optional<String> outward) {}

    private record FieldRow(Optional<String> name, Optional<Boolean> required, Optional<SchemaRow> schema, List<JsonNode> allowedValues)
    {
        private FieldRow
        {
            allowedValues = Optional.ofNullable(allowedValues).map(ImmutableList::copyOf).orElse(ImmutableList.of());
        }
    }

    private record SchemaRow(Optional<String> type) {}

    private record TransitionRow(Optional<String> id, Optional<String> name, Optional<StatusRow> to) {}

    /** Jira returns parentId on replies, although its published comment schema omits the field. */
    private record CommentRow(Optional<String> id, Optional<String> parentId, Optional<PersonRow> author, Optional<String> created, Optional<String> updated) {}
}
