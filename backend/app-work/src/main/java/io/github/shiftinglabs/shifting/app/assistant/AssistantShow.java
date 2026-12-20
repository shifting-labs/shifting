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

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Tool;
import io.github.shiftinglabs.shifting.agent.spi.ReviewTool;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs;
import io.github.shiftinglabs.shifting.app.agenda.AgendaRefs.Kind;
import io.github.shiftinglabs.shifting.core.domain.AssistantDraft;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantList;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Operation;
import io.github.shiftinglabs.shifting.core.domain.AssistantReceipt.Outcome;
import io.github.shiftinglabs.shifting.core.domain.AssistantStandards;
import io.github.shiftinglabs.shifting.core.domain.AssistantTaskDraft;
import io.github.shiftinglabs.shifting.core.domain.UserWords;
import io.github.shiftinglabs.shifting.core.domain.Workspace;
import io.github.shiftinglabs.shifting.core.store.WorkspaceStore;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.agent.spi.ToolSchemas.object;
import static io.github.shiftinglabs.shifting.app.assistant.AssistantToolCalls.read;
import static io.github.shiftinglabs.shifting.app.assistant.AssistantToolCalls.reply;
import static io.github.shiftinglabs.shifting.app.utils.ContextText.clip;
import static java.util.Objects.requireNonNull;

/**
 * The {@code assistant_show} tool: what the assistant shows the user. A list names refs the user could see, on screen or handed out in the
 * conversation, and the panel draws each from Shifting's own data, so the assistant never writes a row. An open goes to a page, a
 * repository or such an item only on the user's own words, and leaves a receipt either way. A draft is a new issue the user
 * edits and creates as an Epic with a click. A preference, and the rules the user said make a pull request good, are offers only their
 * click saves.
 */
@Component
class AssistantShow
{
    static final String NAME = "assistant_show";
    private static final int MAXIMUM_ARGUMENTS = 16 * 1024;
    private static final int TITLE = 80;
    private static final int DRAFT_TITLE = 200;
    private static final int DRAFT_BODY = 8000;
    /** The longest preference an offer or its answer keeps: one sentence. */
    static final int PREFERENCE_TEXT = 500;
    /** How many pull request rules one offer holds, and the longest each may be, as Add a rule takes them. */
    static final int STANDARDS = 10;
    static final int STANDARD_TEXT = 1000;
    /** What a list can draw: the items Shifting keeps, not the cards and repositories a message may also name. */
    private static final Set<Kind> LISTED = ImmutableSet.of(Kind.PR, Kind.ISSUE, Kind.JIRA, Kind.TASK, Kind.REVIEW, Kind.WORK, Kind.EPIC);
    private static final Map<String, AssistantList.Style> STYLES = ImmutableMap.of(
            "rows", AssistantList.Style.ROWS,
            "cards", AssistantList.Style.CARDS,
            "timeline", AssistantList.Style.TIMELINE);
    private static final Map<String, Set<String>> FIELDS = ImmutableMap.of(
            "list", ImmutableSet.of("op", "style", "title", "refs"),
            "open", ImmutableSet.of("op", "ref", "page", "tab", "words"),
            "draft_epic", ImmutableSet.of("op", "workspace", "title", "body"),
            "draft_task", ImmutableSet.of("op", "workspace", "words", "notes", "files"),
            "preference", ImmutableSet.of("op", "body"),
            "standards", ImmutableSet.of("op", "rules", "workspace"));
    // Twins of WORKSPACE_TABS in AppSidebar.tsx, by the names the app shows.
    private static final Map<String, String> TABS = ImmutableMap.of(
            "home", "Home",
            "tasks", "Tasks",
            "prs", "Pull requests",
            "issues", "Work items",
            "commits", "Commits",
            "context", "Memory",
            "artifacts", "Artifacts");
    // Twins of the sidebar's AppPage in AppSidebar.tsx and the Settings sections in settings/routes.ts, by the names the app shows; change them together.
    private static final Map<String, String> PAGES = ImmutableMap.<String, String>builder()
            .put("home", "Home")
            .put("workspaces", "Workspaces")
            .put("teams", "Circles")
            .put("calendar", "Calendar")
            .put("recent", "Recent")
            .put("pulls", "Pull requests")
            .put("jira", "Jira")
            .put("gmail", "Gmail")
            .put("settings", "Settings")
            .put("settings/general", "Settings · General")
            .put("settings/appearance", "Settings · Appearance")
            .put("settings/browser", "Settings · Browser")
            .put("settings/models", "Settings · Models")
            .put("settings/rules", "Settings · Rules")
            .put("settings/workflow", "Settings · Workflow")
            .put("settings/features", "Settings · Features")
            .put("settings/github", "Settings · GitHub")
            .put("settings/jira", "Settings · Jira")
            .put("settings/google", "Settings · Google Workspace")
            .buildOrThrow();

    private final AssistantActions actions;
    private final AssistantRows rows;
    private final WorkspaceStore workspaces;
    private final ObjectMapper mapper;
    private final Clock clock;

    AssistantShow(AssistantActions actions, AssistantRows rows, WorkspaceStore workspaces, ObjectMapper mapper, Clock clock)
    {
        this.actions = requireNonNull(actions, "actions is null");
        this.rows = requireNonNull(rows, "rows is null");
        this.workspaces = requireNonNull(workspaces, "workspaces is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    /**
     * The tool for one message: it shows only what that message had on screen or the conversation handed out, opens only on its words, and adds
     * what it shows and the receipts it leaves through {@code items}.
     */
    Tool tool(AssistantItem message, AssistantContext context, Consumer<AssistantItem> items)
    {
        checkArgument(message.kind() == AssistantItem.Kind.USER, "only a user's message can show");
        Map<String, Object> schema = object(ImmutableMap.<String, Object>builder()
                .put("op", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(FIELDS.keySet())))
                .put("style", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(STYLES.keySet()),
                        "description", "rows by default; cards for a few items that need the user; timeline for history"))
                .put("title", ImmutableMap.of("type", "string", "description", "list: a few words that name the list; draft_epic: the issue's title"))
                .put("refs", ImmutableMap.of("type", "array", "items", ImmutableMap.of("type", "string"), "maxItems", AssistantList.MAXIMUM_REFS,
                        "description", "list: refs that assistant_context returned or that are on screen, in the order to show them"))
                .put("ref", ImmutableMap.of("type", "string", "description", "open: an item's ref that assistant_context returned or that is on screen, or a "
                        + "repository's ws: ref from start_options"))
                .put("page", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(PAGES.keySet()), "description", "open: a page of the app or a Settings section"))
                .put("tab", ImmutableMap.of("type", "string", "enum", ImmutableList.copyOf(TABS.keySet()), "description", "open with a ws: ref: the repository's tab, home "
                        + "by default; prs is Pull requests, issues is Work items, context is Memory"))
                .put("words", ImmutableMap.of("type", "string", "description", "open: the user's exact words in their latest message that ask for it; draft_task: "
                        + "their exact words that say what the task is to do"))
                .put("workspace", ImmutableMap.of("type", "string", "description", "draft_epic: the ws: ref from start_options of the repository the issue goes to; "
                        + "draft_task: the repository the task runs in; standards: that ref only when the user named one repository, left out for every repository"))
                .put("notes", ImmutableMap.of("type", "string", "description", "draft_task: your notes for the task, as start_task takes them, for the user to edit"))
                .put("files", ImmutableMap.of("type", "array", "items", ImmutableMap.of("type", "string"), "description", "draft_task: names of files the user added "
                        + "earlier in this conversation that the task needs, as start_task takes them"))
                .put("body", ImmutableMap.of("type", "string", "description", "draft_epic: the issue's description for the user to edit; preference: the standing "
                        + "choice in one sentence, in the user's words"))
                .put("rules", ImmutableMap.of("type", "array", "items", ImmutableMap.of("type", "string"), "maxItems", STANDARDS,
                        "description", "standards: each check a pull request must pass to be good, one check a rule, in the user's words"))
                .buildOrThrow(), "op");
        return ReviewTool.of(NAME, "Show the user several items as a list in the panel, which the app draws from its own data; open a page, a repository or an "
                + "item when the user's latest message asks, with a receipt; draft a new issue that the user edits and creates as an Epic with a click; draft a task "
                + "with your notes, which the user looks over and starts with a click; "
                + "offer to keep a standing choice the user stated, or the rules they said make a pull request good, which they save with a click; or "
                + "make today's agenda when the user's latest message asks.", schema,
                arguments -> call(message, context, items, arguments));
    }

    private String call(AssistantItem message, AssistantContext context, Consumer<AssistantItem> items, String arguments)
    {
        try {
            JsonNode body = read(mapper, arguments, MAXIMUM_ARGUMENTS, FIELDS);
            String op = body.path("op").asText();
            return switch (op) {
                case "list" -> list(message, context, items, body);
                case "open" -> open(message, context, items, body);
                case "preference" -> preference(message, items, body);
                case "standards" -> standards(message, context, items, body);
                case "draft_task" -> draftTask(message, context, items, body);
                default -> draft(message, context, items, body);
            };
        }
        catch (JsonProcessingException invalid) {
            return reply("error", "arguments are not JSON", ImmutableList.of());
        }
        catch (IllegalArgumentException invalid) {
            return reply("error", invalid.getMessage(), ImmutableList.of());
        }
    }

    /** Keeps the refs the user could see, in the assistant's order, and names the ones it drops. */
    private String list(AssistantItem message, AssistantContext context, Consumer<AssistantItem> items, JsonNode body)
    {
        AssistantList.Style style = Optional.ofNullable(STYLES.get(body.path("style").asText("rows")))
                .orElseThrow(() -> new IllegalArgumentException("style must be one of " + String.join(", ", STYLES.keySet())));
        String title = body.path("title").asText("").strip();
        checkArgument(!title.isEmpty(), "list needs a title");
        JsonNode refs = body.path("refs");
        checkArgument(refs.isArray() && !refs.isEmpty(), "list needs refs");
        checkArgument(refs.size() <= AssistantList.MAXIMUM_REFS, "a list holds at most %s refs", AssistantList.MAXIMUM_REFS);
        Set<String> shown = actions.shown(message, context);
        Set<String> kept = new LinkedHashSet<>();
        Set<String> dropped = new LinkedHashSet<>();
        for (JsonNode ref : refs) {
            checkArgument(ref.isTextual(), "refs are strings");
            String named = ref.asText().strip();
            (LISTED.contains(AgendaRefs.kind(named)) && shown.contains(named) ? kept : dropped).add(named);
        }
        if (kept.isEmpty()) {
            return reply("refused", "None of those refs are on screen or handed out in this conversation; read them with assistant_context first", ImmutableList.copyOf(dropped));
        }
        items.accept(AssistantItem.list(message.conversationId(), clock.instant(), clip(title, TITLE), new AssistantList(style, ImmutableList.copyOf(kept))));
        return reply("done", dropped.isEmpty() ? "Showed " + kept.size() : "Showed " + kept.size() + "; dropped the refs not on screen or handed out in this conversation",
                ImmutableList.copyOf(dropped));
    }

    /** Goes where the user's own words ask: a page of the app, a watched repository, or an item they could see. Done or refused, it leaves a receipt. */
    private String open(AssistantItem message, AssistantContext context, Consumer<AssistantItem> items, JsonNode body)
    {
        checkArgument(body.path("words").isTextual(), "open needs the user's words");
        String words = body.path("words").asText();
        Optional<String> ref = text(body, "ref");
        Optional<String> page = text(body, "page");
        Optional<String> tab = text(body, "tab");
        boolean repository = ref.map(named -> AgendaRefs.kind(named) == Kind.WORKSPACE).orElse(false);
        checkArgument(ref.isPresent() != page.isPresent(), "open takes a ref or a page");
        checkArgument(page.map(PAGES::containsKey).orElse(true), "page must be one of %s", String.join(", ", PAGES.keySet()));
        checkArgument(repository || ref.map(named -> LISTED.contains(AgendaRefs.kind(named))).orElse(true), "open takes an item's or a repository's ref, or a page");
        checkArgument(repository || tab.isEmpty(), "only a ws: ref takes a tab");
        checkArgument(tab.map(TABS::containsKey).orElse(true), "tab must be one of %s", String.join(", ", TABS.keySet()));
        Optional<String> unsaid = UserWords.unsaid(message.text(), words);
        if (unsaid.isPresent()) {
            return receipt(message, items, unsaid.orElseThrow(), AssistantReceipt.refused(Operation.OPEN, Optional.empty()), words);
        }
        if (page.isPresent()) {
            return receipt(message, items, "Opened " + PAGES.get(page.orElseThrow()), opened(page.orElseThrow()), words);
        }
        String named = ref.orElseThrow();
        if (repository) {
            // ponytail: a repository's page shows nothing a watched repository's name doesn't already, so it needs no on-screen check.
            Optional<Workspace> watched = workspaces.findById(AgendaRefs.id(named));
            if (watched.isEmpty()) {
                return receipt(message, items, "That repository is not watched any more", AssistantReceipt.refused(Operation.OPEN, Optional.empty()), words);
            }
            String where = watched.orElseThrow().monitoredRepository().fullName() + tab.filter(value -> !value.equals("home")).map(value -> " · " + TABS.get(value)).orElse("");
            return receipt(message, items, "Opened " + where, opened("workspaces/" + watched.orElseThrow().id() + tab.map(value -> "/" + value).orElse("")), words);
        }
        if (!actions.shown(message, context).contains(named)) {
            return receipt(message, items, "That isn't on screen", AssistantReceipt.refused(Operation.OPEN, Optional.empty()), words);
        }
        // Where it opens and what it is called come from the stores now, not from what the assistant was told.
        Optional<AssistantRow> row = Optional.ofNullable(rows.rows(ImmutableList.of(named)).get(named));
        if (row.isEmpty()) {
            return receipt(message, items, "That isn't in Shifting any more", AssistantReceipt.refused(Operation.OPEN, Optional.empty()), words);
        }
        return receipt(message, items, "Opened “" + clip(row.orElseThrow().title(), TITLE) + "”", AssistantReceipt.done(Operation.OPEN, Optional.of(row.orElseThrow().target())),
                words);
    }

    /** Puts a new issue in front of the user to edit and create as an Epic; the assistant itself creates nothing. */
    private String draft(AssistantItem message, AssistantContext context, Consumer<AssistantItem> items, JsonNode body)
    {
        String repository = body.path("workspace").asText("").strip();
        String title = body.path("title").asText("").strip();
        checkArgument(repository.startsWith("ws:"), "draft_epic needs a ws: ref");
        checkArgument(!title.isEmpty(), "draft_epic needs a title");
        if (!actions.shown(message, context).contains(repository)) {
            return reply("refused", "That repository isn't on screen or handed out in this conversation; read start_options first", ImmutableList.of());
        }
        Optional<Workspace> watched = workspaces.findById(repository.substring("ws:".length()));
        if (watched.isEmpty()) {
            return reply("refused", "That repository is not watched any more", ImmutableList.of());
        }
        AssistantDraft draft = new AssistantDraft(watched.orElseThrow().id(), watched.orElseThrow().monitoredRepository().fullName(),
                clip(body.path("body").asText("").strip(), DRAFT_BODY), UUID.randomUUID().toString());
        items.accept(AssistantItem.draft(message.conversationId(), clock.instant(), clip(title, DRAFT_TITLE), draft));
        return reply("done", "Showed the draft; the user edits it and creates the issue as an Epic with a click", ImmutableList.of());
    }

    /** Puts a task on the user's words in front of them with the notes it would read first; the assistant itself starts nothing. */
    private String draftTask(AssistantItem message, AssistantContext context, Consumer<AssistantItem> items, JsonNode body)
    {
        String repository = body.path("workspace").asText("").strip();
        String words = body.path("words").asText("").strip();
        checkArgument(repository.startsWith("ws:"), "draft_task needs a ws: ref");
        Optional<String> unsaid = UserWords.unsaid(message.text(), words);
        if (unsaid.isPresent()) {
            return reply("refused", unsaid.orElseThrow(), ImmutableList.of());
        }
        if (!actions.shown(message, context).contains(repository)) {
            return reply("refused", "That repository isn't on screen or handed out in this conversation; read start_options first", ImmutableList.of());
        }
        Optional<Workspace> watched = workspaces.findById(repository.substring("ws:".length()));
        if (watched.isEmpty()) {
            return reply("refused", "That repository is not watched any more", ImmutableList.of());
        }
        AssistantTaskDraft draft = new AssistantTaskDraft(watched.orElseThrow().id(), watched.orElseThrow().monitoredRepository().fullName(),
                clip(body.path("notes").asText("").strip(), AssistantActions.NOTES), UUID.randomUUID().toString());
        items.accept(AssistantItem.taskDraft(message.conversationId(), clock.instant(), words, draft).withFiles(actions.filesFor(message, body)));
        return reply("done", "Showed the draft; the user looks it over and starts the task with a click", ImmutableList.of());
    }

    /** Puts a standing choice the user stated in front of them to save as a Global skill; the assistant itself saves nothing. */
    private String preference(AssistantItem message, Consumer<AssistantItem> items, JsonNode body)
    {
        String sentence = body.path("body").asText("").strip();
        checkArgument(!sentence.isEmpty(), "preference needs the choice in body");
        checkArgument(sentence.length() <= PREFERENCE_TEXT, "a preference is one sentence of up to %s characters", PREFERENCE_TEXT);
        items.accept(AssistantItem.preference(message.conversationId(), clock.instant(), sentence));
        return reply("done", "Showed the preference; once the user saves it, every task and you follow it", ImmutableList.of());
    }

    /** Puts the rules the user said make a pull request good in front of them to save for briefs to check; the assistant itself saves nothing. */
    private String standards(AssistantItem message, AssistantContext context, Consumer<AssistantItem> items, JsonNode body)
    {
        JsonNode named = body.path("rules");
        checkArgument(named.isArray() && !named.isEmpty(), "standards needs rules");
        Set<String> rules = new LinkedHashSet<>();
        for (JsonNode rule : named) {
            checkArgument(rule.isTextual(), "rules are strings");
            // A rule is one line, as the brief's lists keep them.
            rule.asText().lines().map(String::strip).filter(line -> !line.isEmpty()).forEach(rules::add);
        }
        checkArgument(!rules.isEmpty() && rules.size() <= STANDARDS, "standards holds 1 to %s rules", STANDARDS);
        checkArgument(rules.stream().allMatch(rule -> rule.length() <= STANDARD_TEXT), "a rule is up to %s characters", STANDARD_TEXT);
        String repository = body.path("workspace").asText("").strip();
        AssistantStandards where = new AssistantStandards(Optional.empty(), Optional.empty());
        if (!repository.isEmpty()) {
            checkArgument(repository.startsWith("ws:"), "standards takes a ws: ref, or none for every repository");
            if (!actions.shown(message, context).contains(repository)) {
                return reply("refused", "That repository isn't on screen or handed out in this conversation; read start_options first", ImmutableList.of());
            }
            Optional<Workspace> watched = workspaces.findById(repository.substring("ws:".length()));
            if (watched.isEmpty()) {
                return reply("refused", "That repository is not watched any more", ImmutableList.of());
            }
            where = new AssistantStandards(Optional.of(watched.orElseThrow().id()), Optional.of(watched.orElseThrow().monitoredRepository().fullName()));
        }
        items.accept(AssistantItem.standards(message.conversationId(), clock.instant(), ImmutableList.copyOf(rules), where));
        return reply("done", "Showed the rules; once the user saves them, every brief checks each one", ImmutableList.of());
    }

    private static AssistantReceipt opened(String page)
    {
        return new AssistantReceipt(Operation.OPEN, Outcome.DONE, Optional.empty(), Optional.empty(), Optional.of(page), Optional.empty(), Optional.empty(), Optional.empty());
    }

    /** Leaves the receipt the user reads, with the words the assistant acted on, and tells the assistant the same line. */
    private String receipt(AssistantItem message, Consumer<AssistantItem> items, String line, AssistantReceipt receipt, String words)
    {
        AssistantReceipt spoken = receipt.withWords(words);
        // OPEN belongs to the requesting device even when another device has this same conversation visible.
        items.accept(receipt.operation() == Operation.OPEN && message.key().isPresent()
                ? AssistantItem.receipt(message.conversationId(), clock.instant(), line, spoken, message.key().orElseThrow())
                : AssistantItem.receipt(message.conversationId(), clock.instant(), line, spoken));
        return reply(receipt.outcome().name().toLowerCase(Locale.ROOT), line, ImmutableList.of());
    }

    private static Optional<String> text(JsonNode body, String field)
    {
        return Optional.of(body.path(field).asText("").strip()).filter(value -> !value.isEmpty());
    }

    /** What the tool tells the assistant: what came of the call, and the refs it dropped, if any. */}
