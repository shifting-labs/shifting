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
package io.github.shiftinglabs.shifting.app.web;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.TurnId;
import io.github.shiftinglabs.shifting.app.activity.GrowthView;
import io.github.shiftinglabs.shifting.app.activity.Lately;
import io.github.shiftinglabs.shifting.app.agent.TaskFile;
import io.github.shiftinglabs.shifting.app.assistant.AssistantCalendar;
import io.github.shiftinglabs.shifting.app.assistant.AssistantDecisions;
import io.github.shiftinglabs.shifting.app.assistant.AssistantFiles;
import io.github.shiftinglabs.shifting.app.assistant.AssistantPermissions;
import io.github.shiftinglabs.shifting.app.assistant.AssistantService;
import io.github.shiftinglabs.shifting.app.assistant.AssistantSettings;
import io.github.shiftinglabs.shifting.app.assistant.AssistantSummary;
import io.github.shiftinglabs.shifting.app.assistant.AssistantView;
import io.github.shiftinglabs.shifting.app.assistant.CardTalkView;
import io.github.shiftinglabs.shifting.core.domain.AssistantAsk;
import io.github.shiftinglabs.shifting.core.domain.AssistantConversation;
import io.github.shiftinglabs.shifting.core.domain.AssistantItem;
import io.github.shiftinglabs.shifting.core.domain.AssistantPage;
import io.github.shiftinglabs.shifting.core.domain.AssistantTarget;
import io.github.shiftinglabs.shifting.core.domain.DelegatedPick;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api")
public class AssistantController
{
    private static final int REF = 200;
    private static final int VISIBLE = 100;
    private static final int SHARED = 200;

    private final AssistantService assistant;
    private final AssistantSettings settings;
    private final Lately lately;
    private final GrowthView growth;
    private final AssistantDecisions decisions;

    public AssistantController(AssistantService assistant, AssistantSettings settings, Lately lately, GrowthView growth, AssistantDecisions decisions)
    {
        this.assistant = requireNonNull(assistant, "assistant is null");
        this.settings = requireNonNull(settings, "settings is null");
        this.lately = requireNonNull(lately, "lately is null");
        this.growth = requireNonNull(growth, "growth is null");
        this.decisions = requireNonNull(decisions, "decisions is null");
    }

    /** Each kind of decision the Assistant reads for the user: its level, and how often its pick matched the user's own answer. */
    @GetMapping("/assistant/decisions")
    public List<AssistantDecisions.KindRecord> decisions()
    {
        return decisions.record();
    }

    /** The user moved a kind of decision to a level. */
    @PutMapping("/assistant/decisions/{kind}")
    public List<AssistantDecisions.KindRecord> moveDecision(@PathVariable String kind, @RequestBody MoveRequest request)
    {
        return decisions.move(DelegatedPick.Kind.valueOf(kind), request.level());
    }

    /** The user said an answer the Assistant gave for them was wrong: a card's, or the question its turn went on with. */
    @PostMapping("/assistant/decisions/wrong")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void wrongDecision(@RequestBody WrongRequest request)
    {
        checkArgument(request.approvalId().isPresent() != request.answerTurnId().isPresent(), "name either the card or the answer's turn");
        checkOptionalText(request.approvalId(), "approvalId", REF);
        request.approvalId().ifPresent(decisions::wrong);
        request.answerTurnId().map(TurnId::valueOf).ifPresent(decisions::wrongAnswer);
    }

    /** What the Assistant would pick for a card or question that waits on the user, when it suggests that kind. */
    @GetMapping("/assistant/decisions/suggestion")
    public Optional<Suggestion> suggestion(@RequestParam String id)
    {
        checkText(id, "id", REF);
        return decisions.suggestion(id).map(pick -> new Suggestion(pick.pick(), pick.answers(), pick.because()));
    }

    /** What the user has been doing lately: the summary and their areas, read from stored work only. */
    @GetMapping("/assistant/lately")
    public Lately.View lately()
    {
        return lately.view();
    }

    /** Each area's growth week by week and the medals earned, read from the kept gains. */
    @GetMapping("/assistant/growth")
    public GrowthView.View growth()
    {
        return growth.view();
    }

    /** The user acknowledged the new medals, so they stop showing as new. */
    @PostMapping("/assistant/medals/seen")
    public GrowthView.View seeMedals()
    {
        return growth.acknowledge();
    }

    @GetMapping("/assistant/conversations")
    public List<AssistantSummary> conversations()
    {
        return assistant.conversations();
    }

    @GetMapping("/assistant/conversations/{conversationId}")
    public AssistantView conversation(@PathVariable String conversationId)
    {
        checkConversation(conversationId);
        return assistant.conversation(conversationId);
    }

    /** What became of the conversation's messages to the agents of the card {@code onScreen}, and what the next one to each would share. */
    @GetMapping("/assistant/conversations/{conversationId}/agents")
    public CardTalkView cardTalk(@PathVariable String conversationId, @RequestParam Optional<String> onScreen)
    {
        checkConversation(conversationId);
        checkOptionalText(onScreen, "onScreen", REF);
        return assistant.cardTalk(conversationId, onScreen);
    }

    @PostMapping("/assistant/messages")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted send(@RequestBody MessageRequest request)
    {
        return send(request, ImmutableList.of());
    }

    /** A message with files, each part named as its folder will have it; {@code added} says what the user calls each, in the same order. */
    @PostMapping(value = "/assistant/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted sendWithFiles(@RequestPart("request") MessageRequest request, @RequestPart("added") List<AddedFile> added, @RequestPart("files") List<MultipartFile> files)
            throws IOException
    {
        checkArgument(files.size() == added.size() && files.size() <= AssistantFiles.MAXIMUM_FILES, "Add up to %s files", AssistantFiles.MAXIMUM_FILES);
        ImmutableList.Builder<AssistantFiles.Added> read = ImmutableList.builder();
        for (int index = 0; index < files.size(); index++) {
            MultipartFile file = files.get(index);
            read.add(new AssistantFiles.Added(new TaskFile(Optional.ofNullable(file.getOriginalFilename()).orElse(""), file.getBytes()), added.get(index).title(),
                    added.get(index).picture()));
        }
        return send(request, read.build());
    }

    private Accepted send(MessageRequest request, List<AssistantFiles.Added> files)
    {
        checkConversation(request.conversationId());
        checkText(request.text(), "text", AssistantService.MAXIMUM_TEXT);
        checkText(request.key(), "key", REF);
        List<String> visible = request.visible().orElse(ImmutableList.of());
        checkArgument(visible.size() <= VISIBLE, "visible lists at most %s cards", VISIBLE);
        visible.forEach(ref -> checkText(ref, "visible ref", REF));
        checkOptionalText(request.onScreen(), "onScreen", REF);
        List<String> shared = request.shared().orElse(ImmutableList.of());
        checkArgument(shared.size() <= SHARED, "shared lists at most %s messages", SHARED);
        shared.forEach(id -> checkText(id, "shared id", REF));
        request.target().ifPresent(target -> checkText(target.ref(), "target ref", REF));
        return new Accepted(assistant.send(request.conversationId(), request.text(), visible, request.onScreen(), request.key(), shared,
                request.ask().map(this::question), request.intent(), request.target(), files, () -> {}));
    }

    private AssistantAsk question(BrowserQuestion request)
    {
        AssistantAsk ask = new AssistantAsk(request.pages(), request.quote(), Optional.empty());
        return request.jira().map(site -> assistant.withJira(ask, site.connectionId(), site.cloudId())).orElse(ask);
    }

    @PostMapping("/assistant/stop")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void stop(@RequestBody RetryRequest request)
    {
        checkConversation(request.conversationId());
        assistant.stop(request.conversationId());
    }

    @PostMapping("/assistant/retry")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted retry(@RequestBody RetryRequest request)
    {
        checkConversation(request.conversationId());
        return new Accepted(assistant.retry(request.conversationId()));
    }

    /** A card the user answered with its own button in the panel; the conversation keeps its receipt. */
    @PostMapping("/assistant/answers")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void answered(@RequestBody AnsweredRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.approvalId(), "approvalId", REF);
        assistant.answered(request.conversationId(), request.approvalId());
    }

    /** The user's own words to the task a report named, sent with no model between them; the conversation keeps the receipt. */
    @PostMapping("/assistant/replies")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Accepted reply(@RequestBody ReplyRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        checkText(request.text(), "text", AssistantService.MAXIMUM_TEXT);
        checkText(request.key(), "key", REF);
        return new Accepted(assistant.reply(request.conversationId(), request.itemId(), request.text(), request.key()));
    }

    /**
     * The user's own words to the task a result card names, from its button or reply box; the card keeps the receipt. Words that answer a
     * question whose pull request moved since are not sent: the answer says what moved, and the card sends them again without naming it.
     */
    @PostMapping("/assistant/task-words")
    public TaskWordsSent sendToTask(@RequestBody TaskWordsRequest request)
    {
        checkText(request.taskId(), "taskId", REF);
        checkText(request.text(), "text", AssistantService.MAXIMUM_TEXT);
        checkText(request.key(), "key", REF);
        Optional<String> moved = request.asked().flatMap(assistant::moved);
        if (moved.isPresent()) {
            return new TaskWordsSent(false, moved);
        }
        return new TaskWordsSent(assistant.sendToTask(request.taskId(), request.text(), request.key()), Optional.empty());
    }

    /** Brings back a card a check took off Home, once the user asks for it anyway. */
    @PostMapping("/assistant/cards/ask-anyway")
    public CardAskedAnyway askAnyway(@RequestBody CardRequest request)
    {
        checkText(request.card(), "card", 512);
        return new CardAskedAnyway(assistant.askAnyway(request.card()));
    }

    /** A draft the user created with its own button in the panel; the conversation keeps its receipt. */
    @PostMapping("/assistant/drafts")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void drafted(@RequestBody DraftedRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        assistant.drafted(request.conversationId(), request.itemId());
    }

    /** A task the assistant drafted, started with the draft's own Start button and the words and notes the user left there; the conversation keeps its receipt. */
    @PostMapping("/assistant/task-drafts")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void startDraft(@RequestBody TaskDraftRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        checkText(request.words(), "words", AssistantService.MAXIMUM_TEXT);
        assistant.startDraft(request.conversationId(), request.itemId(), request.words().strip(), Optional.ofNullable(request.notes()).orElse("").strip());
    }

    /** A pull request the user approved, merged or closed with its card's own button in the panel; the conversation keeps its receipt. */
    @PostMapping("/assistant/pull-actions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void pullActed(@RequestBody PullActedRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.ref(), "ref", REF);
        checkText(request.action(), "action", REF);
        assistant.pullActed(request.conversationId(), request.ref(), request.action());
    }

    /** What the user answered on a rule the assistant offered: Save, with the rule as offered or edited, or Not now. */
    @PostMapping("/assistant/rules")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void ruled(@RequestBody RuledRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        assistant.ruled(request.conversationId(), request.itemId(), request.text());
    }

    /** What the user answered on a preference the assistant offered: Save, with the sentence as offered or reworded, or Not now. */
    @PostMapping("/assistant/preferences")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void preferred(@RequestBody RuledRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        assistant.preferred(request.conversationId(), request.itemId(), request.text());
    }

    /** What the user answered on a Slack message the assistant offered: sent through the Slack group's page, or Not now. */
    @PostMapping("/assistant/slack")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void slackAnswered(@RequestBody SlackAnswerRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        assistant.slackAnswered(request.conversationId(), request.itemId(), request.sent());
    }

    /** What the user answered on a comment the assistant offered: Post, with the comment as offered or edited, or Not now. */
    @PostMapping("/assistant/comments")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void commentAnswered(@RequestBody RuledRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        assistant.commentAnswered(request.conversationId(), request.itemId(), request.text());
    }

    /** What the user answered on an event, a move or an email the assistant offered on the Calendar. */
    @PostMapping("/assistant/calendar")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void calendarAnswered(@RequestBody CalendarRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        assistant.calendarAnswered(request.conversationId(), request.itemId(), new AssistantCalendar.Answer(request.send(), request.time(), request.remind(),
                request.subject(), request.body(), request.edited()));
    }

    /** The conversations begun on the Calendar in the last week, newest first. */
    @GetMapping("/assistant/calendar/conversations")
    public List<AssistantSummary> calendarConversations()
    {
        return assistant.calendarConversations();
    }

    /** Undo on a reminder the assistant set: removes it. */
    @PostMapping("/assistant/calendar/undo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void reminderUndone(@RequestBody RuledRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        assistant.reminderUndone(request.conversationId(), request.itemId());
    }

    /** What the user answered on pull request rules the assistant offered: Save, with the rules they kept, or Not now. */
    @PostMapping("/assistant/standards")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void standardsAnswered(@RequestBody StandardsRequest request)
    {
        checkConversation(request.conversationId());
        checkText(request.itemId(), "itemId", REF);
        assistant.standardsAnswered(request.conversationId(), request.itemId(), request.rules());
    }

    @GetMapping("/settings/assistant")
    public AssistantPermissions permissions()
    {
        return settings.permissions();
    }

    @PutMapping("/settings/assistant")
    public AssistantPermissions savePermissions(@RequestBody AssistantPermissions permissions)
    {
        return settings.save(permissions);
    }

    private static void checkConversation(String conversationId)
    {
        checkArgument(AssistantConversation.isId(conversationId), "conversationId is not a conversation id");
    }

    /**
     * @param conversationId the conversation the message goes on; the panel names a new one itself
     * @param visible the refs of the cards on screen when the message was sent
     * @param onScreen the ref of the page the user is looking at
     * @param key the sender's own key for this message, so sending it twice adds it once
     * @param ask a question asked in the browser: its pages and selected text, whose records check their own limits
     * @param intent what the user picked the message to do in the bar; empty leaves it to the assistant
     */
    /**
     * @param target what the user pointed at from the bar
     */
    public record MessageRequest(String conversationId, String text, Optional<List<String>> visible, Optional<String> onScreen, String key, Optional<List<String>> shared,
            Optional<BrowserQuestion> ask, Optional<AssistantItem.Intent> intent, Optional<AssistantTarget> target) {}

    /** What the user calls a file, and a picture's media type. */
    public record AddedFile(String title, Optional<String> picture) {}

    public record BrowserQuestion(List<AssistantPage> pages, Optional<String> quote, Optional<JiraSite> jira) {}

    public record JiraSite(String connectionId, String cloudId) {}

    public record Accepted(String itemId) {}

    public record MoveRequest(AssistantDecisions.Level level)
    {
        public MoveRequest
        {
            checkArgument(level != null, "level is null");
        }
    }

    /**
     * @param approvalId the card the Assistant allowed
     * @param answerTurnId the turn that went on with the Assistant's answer to a question
     */
    public record WrongRequest(Optional<String> approvalId, Optional<String> answerTurnId) {}

    /**
     * @param answers the option picked for each question, keyed by the question's text, when the pick answers questions
     */
    public record Suggestion(DelegatedPick.Pick pick, Map<String, String> answers, String because) {}

    public record RetryRequest(String conversationId) {}

    /**
     * @param conversationId the conversation on screen, or a new one the receipt begins
     */
    public record AnsweredRequest(String conversationId, String approvalId) {}

    public record DraftedRequest(String conversationId, String itemId) {}

    /**
     * @param notes what the task reads before the words; empty for none
     */
    public record TaskDraftRequest(String conversationId, String itemId, String words, String notes) {}

    /**
     * @param ref the pull request's pr: ref
     * @param action approve, merge or close
     */
    public record PullActedRequest(String conversationId, String ref, String action) {}

    /**
     * @param text the rule or the preference to save, or the comment to post, as offered or as the user edited it; absent for Not now
     */
    public record RuledRequest(String conversationId, String itemId, Optional<String> text) {}

    /**
     * The user's answer on an offered Slack message.
     *
     * @param sent whether the desktop posted it through the Slack group's page; false for Not now
     */
    public record SlackAnswerRequest(String conversationId, String itemId, boolean sent) {}

    /**
     * @param send Send invite, Move and send or Send; false for Cancel
     * @param time which of the offered times
     * @param remind whether the offered reminder stays on
     * @param subject the email's subject as the user left it
     * @param body the email's words as the user left them
     * @param edited sent from the event editor, so nothing more goes to Google
     */
    public record CalendarRequest(String conversationId, String itemId, boolean send, int time, boolean remind, Optional<String> subject, Optional<String> body,
            boolean edited) {}

    /**
     * @param rules the offered pull request rules the user kept; absent for Not now
     */
    public record StandardsRequest(String conversationId, String itemId, Optional<List<String>> rules) {}

    /**
     * @param itemId the report replied on
     * @param key the sender's own key for this reply, so sending it twice sends it once
     */
    public record ReplyRequest(String conversationId, String itemId, String text, String key) {}

    /**
     * @param asked the read behind the question these words answer; empty when they answer none, or go anyway
     */
    public record TaskWordsRequest(String taskId, String text, String key, Optional<String> asked) {}

    /**
     * @param moved why the words were not sent: what changed since the question was asked
     */
    public record TaskWordsSent(boolean queued, Optional<String> moved) {}

    public record CardRequest(String card) {}

    /**
     * @param shown whether the card is on Home again; its task may have moved on since
     */
    public record CardAskedAnyway(boolean shown) {}
}
