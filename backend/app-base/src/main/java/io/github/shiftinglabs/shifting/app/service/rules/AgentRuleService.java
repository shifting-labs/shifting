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
package io.github.shiftinglabs.shifting.app.service.rules;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.Sets;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalScope;
import io.github.shiftinglabs.shifting.core.domain.RuleAuthorization;
import io.github.shiftinglabs.shifting.core.domain.RuleRun;
import io.github.shiftinglabs.shifting.core.store.AppSettingsStore;
import io.github.shiftinglabs.shifting.core.store.RuleRunStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.UnaryOperator;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/** The user's rules and the built-in ones, kept like skills as one app setting, and their records. */
@Service
public class AgentRuleService
{
    private static final String SETTINGS_KEY = "agent.rules";
    private static final TypeReference<List<AgentRule>> RULE_LIST = new TypeReference<>() {};
    private static final int MAXIMUM_RULES = 50;
    // A rule may move up from Observe once the user answered this many of its runs and agreed with this share of them; activation is offered
    // on the same counts, of a review rule's suggestions used as written or of what a rule that only acts watched the user do.
    static final int MOVE_UP_RUNS = 5;
    static final int MOVE_UP_PERCENT = 80;
    // A merge cannot be taken back, so activating a rule that merges is offered only once this many of its last runs all agreed.
    private static final int MERGE_RUNS = 10;
    /** The jobs a rule does by itself once activated. An issue rule's work only commits on this Mac, and nothing activates it yet. */
    private static final Set<RuleDefinition.Action> ACTIVATED = Sets.immutableEnumSet(RuleDefinition.Action.ALLOW, RuleDefinition.Action.MERGE,
            RuleDefinition.Action.REVIEW, RuleDefinition.Action.FIX, RuleDefinition.Action.CHECK);

    private final AppSettingsStore store;
    private final RuleRunStore runs;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final AtomicLong revision = new AtomicLong();

    public AgentRuleService(AppSettingsStore store, RuleRunStore runs, ObjectMapper mapper, Clock clock)
    {
        this.store = requireNonNull(store, "store is null");
        this.runs = requireNonNull(runs, "runs is null");
        this.mapper = requireNonNull(mapper, "mapper is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public synchronized List<AgentRuleView> list()
    {
        return views(saved());
    }

    /** Durable history survives edits, pauses and deletion; learning uses only the current observation record below. */
    public synchronized List<RuleRun> record(String id)
    {
        checkText(id, "id");
        return runs.findByRule(id);
    }

    public List<RuleRun> recentRuns()
    {
        return runs.recent();
    }

    public List<RuleRun> pendingRuns()
    {
        return runs.pendingAutomatic();
    }

    /** The rules whose record lets them move up to Suggest now, which the Assistant asks about. */
    public synchronized List<AgentRuleView> movable()
    {
        return saved().stream().filter(this::movable).map(rule -> AgentRuleView.of(rule, record(rule))).collect(toImmutableList());
    }

    /**
     * A rule the user agreed with often enough to be asked whether to activate it: the counts since it last moved or the user last said Not
     * now, and when the latest of those runs happened.
     */
    public record ActivationOffer(AgentRuleView rule, int agreed, int answered, Instant latest) {}

    /** The rules whose record earned the question, which the Assistant asks; activating stays the user's click in Settings. */
    public synchronized List<ActivationOffer> activatable()
    {
        ImmutableList.Builder<ActivationOffer> offers = ImmutableList.builder();
        for (AgentRule rule : saved()) {
            RuleDefinition definition = RuleText.parse(rule.text());
            // A review earns it by its suggestions; a rule that only acts has no Suggest, so by what the user did while it watched.
            AgentRule.Mode from = definition.suggests() ? AgentRule.Mode.SUGGEST : AgentRule.Mode.OBSERVE;
            if (rule.mode() != from || rule.paused() || !ACTIVATED.contains(definition.action())) {
                continue;
            }
            List<RuleRun> record = record(rule);
            List<RuleRun> answered = record.stream()
                    .filter(run -> run.suggestion() == definition.suggests() && run.authorization().isEmpty() && run.verdict() != RuleRun.Verdict.PENDING)
                    .filter(run -> rule.keptObserving().map(run.occurredAt()::isAfter).orElse(true))
                    .collect(toImmutableList());
            int agreed = (int) answered.stream().filter(run -> run.verdict() == RuleRun.Verdict.AGREED).count();
            boolean earned = definition.action() == RuleDefinition.Action.MERGE
                    ? answered.size() >= MERGE_RUNS && answered.stream().limit(MERGE_RUNS).allMatch(run -> run.verdict() == RuleRun.Verdict.AGREED)
                    : answered.size() >= MOVE_UP_RUNS && agreed * 100 >= MOVE_UP_PERCENT * answered.size();
            if (earned) {
                offers.add(new ActivationOffer(AgentRuleView.of(rule, record), agreed, answered.size(),
                        answered.stream().map(RuleRun::occurredAt).max(Comparator.naturalOrder()).orElseThrow()));
            }
        }
        return offers.build();
    }

    /** Moves a rule up to Suggest, as the Assistant's card offers, when its record allows it. */
    public synchronized List<AgentRuleView> moveUp(String id)
    {
        checkArgument(movable(rule(id)), "That rule's record does not let it move up yet");
        return replace(id, rule -> new AgentRule(id, rule.text(), AgentRule.Mode.SUGGEST, rule.paused(), rule.recordSince(), rule.keptObserving(), rule.version() + 1));
    }

    /** A direct user action authorizes the displayed revision without relying on observation history. */
    public synchronized List<AgentRuleView> activate(String id, long expectedVersion)
    {
        AgentRule current = rule(id);
        checkArgument(current.version() == expectedVersion, "The rule changed; review its current scope before activating it");
        checkArgument(ACTIVATED.contains(RuleText.parse(current.text()).action()), "This rule's action cannot be activated yet");
        return replace(id, rule -> new AgentRule(id, rule.text(), AgentRule.Mode.AUTO, false, rule.recordSince(), rule.keptObserving(), rule.version() + 1));
    }

    /** The current authorization, checked immediately before an action accepts the rule's scope. */
    public synchronized Optional<RuleAuthorization> authorization(String id, long expectedVersion)
    {
        return saved().stream().filter(rule -> rule.id().equals(id) && rule.version() == expectedVersion && rule.mode() == AgentRule.Mode.AUTO && !rule.paused())
                .map(rule -> new RuleAuthorization(rule.id(), RuleText.parse(rule.text()).name(), rule.version())).findFirst();
    }

    /** Only typed provider facts participate; a command's text and model-written explanations cannot grant access. */
    public synchronized Optional<RuleAuthorization> authorizePermission(ProviderApprovalScope scope, String taskRepository)
    {
        String repository = scope.repository().orElse(taskRepository);
        return saved().stream()
                .filter(rule -> rule.mode() == AgentRule.Mode.AUTO && !rule.paused())
                .filter(rule -> {
                    RuleDefinition definition = RuleText.parse(rule.text());
                    return definition.event() == RuleDefinition.Event.PERMISSION_REQUESTED && definition.action() == RuleDefinition.Action.ALLOW
                            && definition.operations().contains(scope.operation().key()) && definition.hosts().containsAll(scope.hosts())
                            && (definition.repositories().isEmpty() || definition.repositories().contains(repository));
                })
                .map(rule -> new RuleAuthorization(rule.id(), RuleText.parse(rule.text()).name(), rule.version())).findFirst();
    }

    /** A level the user picks on the Rules page; Act stays the Activate dialog's own click. */
    public enum Level { OFF, WATCH, SUGGEST }

    /**
     * Sets the level the user picked. Off pauses the rule where it stands, so picking Act again asks again; Watch and Suggest also resume it.
     * Leaving Suggest or Act for Watch restarts the count toward the next offer. Suggest is the user's to pick once the rule can suggest at all
     * and, while it watches, once its record earns it.
     */
    public synchronized List<AgentRuleView> level(String id, Level level)
    {
        AgentRule current = rule(id);
        return switch (level) {
            case OFF -> replace(id, rule -> new AgentRule(id, rule.text(), rule.mode(), true, rule.recordSince(), rule.keptObserving(), rule.version() + 1));
            case WATCH -> replace(id, rule -> new AgentRule(id, rule.text(), AgentRule.Mode.OBSERVE, false, rule.recordSince(),
                    rule.mode() == AgentRule.Mode.OBSERVE ? rule.keptObserving() : Optional.of(clock.instant()), rule.version() + 1));
            case SUGGEST -> {
                checkArgument(AgentRuleView.of(current, record(current)).suggestable(), "That rule's record does not let it suggest yet");
                yield replace(id, rule -> new AgentRule(id, rule.text(), AgentRule.Mode.SUGGEST, false, rule.recordSince(), rule.keptObserving(), rule.version() + 1));
            }
        };
    }

    /** Keeps a rule observing, or suggesting, for now; the Assistant asks again once more of its runs are answered. */
    public synchronized List<AgentRuleView> keepObserving(String id)
    {
        return replace(id, rule -> new AgentRule(id, rule.text(), rule.mode(), rule.paused(), rule.recordSince(), Optional.of(clock.instant()), rule.version() + 1));
    }

    /** The user dismissed the work a suggestion did, so its run disagrees. */
    public synchronized void dismiss(String id, String key)
    {
        RuleRun run = record(rule(id)).stream().filter(each -> each.key().equals(key)).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown run: " + key));
        checkArgument(run.suggestion() && run.work().isPresent() && run.verdict() == RuleRun.Verdict.PENDING, "Only a suggestion waiting for you can be dismissed");
        runs.save(run.decide(RuleRun.Verdict.DISAGREED));
    }

    /** Changes whenever a rule is saved, for caches that writes to the rules' own setting do not invalidate. */
    public long revision()
    {
        return revision.get();
    }

    /** What the text says, or why it cannot be a rule, without saving it. */
    public RuleDefinition check(String text)
    {
        return RuleText.parse(text);
    }

    /** A new rule starts in Observe, with an empty record. */
    public synchronized List<AgentRuleView> add(String text)
    {
        RuleText.parse(text);
        List<AgentRule> current = saved();
        checkArgument(current.stream().filter(rule -> !BuiltInRules.is(rule.id())).count() < MAXIMUM_RULES, "At most %s rules can be saved", MAXIMUM_RULES);
        return save(ImmutableList.<AgentRule>builder()
                .addAll(current)
                .add(new AgentRule(UUID.randomUUID().toString(), text, AgentRule.Mode.OBSERVE, false, clock.instant(), Optional.empty(), 0))
                .build());
    }

    public synchronized List<AgentRuleView> update(String id, String text)
    {
        checkArgument(!BuiltInRules.is(id), "A built-in rule's text is fixed; write your own rule to change it");
        RuleText.parse(text);
        return replace(id, rule -> edited(rule, text, clock.instant()));
    }

    /** A changed header starts a new observation record; editing an active rule always withdraws its authorization. */
    static AgentRule edited(AgentRule rule, String text, Instant now)
    {
        return RuleText.parse(rule.text()).sameTrigger(RuleText.parse(text))
                ? new AgentRule(rule.id(), text, rule.mode() == AgentRule.Mode.AUTO ? AgentRule.Mode.OBSERVE : rule.mode(),
                        rule.paused(), rule.recordSince(), rule.keptObserving(), rule.version() + 1)
                : new AgentRule(rule.id(), text, AgentRule.Mode.OBSERVE, rule.paused(), now, Optional.empty(), rule.version() + 1);
    }

    public synchronized List<AgentRuleView> pause(String id, boolean paused)
    {
        return replace(id, rule -> new AgentRule(id, rule.text(), rule.mode(), paused, rule.recordSince(), rule.keptObserving(), rule.version() + 1));
    }

    public synchronized List<AgentRuleView> remove(String id)
    {
        checkArgument(!BuiltInRules.is(id), "A built-in rule can be paused, not removed");
        return save(saved().stream().filter(rule -> !rule.id().equals(id)).collect(toImmutableList()));
    }

    private List<AgentRuleView> replace(String id, UnaryOperator<AgentRule> change)
    {
        List<AgentRule> current = saved();
        checkArgument(current.stream().anyMatch(rule -> rule.id().equals(id)), "Unknown rule: %s", id);
        return save(current.stream().map(rule -> rule.id().equals(id) ? change.apply(rule) : rule).collect(toImmutableList()));
    }

    private AgentRule rule(String id)
    {
        return saved().stream().filter(rule -> rule.id().equals(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown rule: " + id));
    }

    private boolean movable(AgentRule rule)
    {
        return rule.mode() == AgentRule.Mode.OBSERVE && !rule.paused() && AgentRuleView.of(rule, record(rule)).suggestable();
    }

    private List<AgentRule> saved()
    {
        List<AgentRule> stored = store.get(SETTINGS_KEY).map(this::decode).orElse(ImmutableList.of());
        List<AgentRule> current = BuiltInRules.current(stored, clock.instant());
        if (!current.equals(stored)) {
            write(current);
        }
        return current;
    }

    private List<AgentRuleView> save(List<AgentRule> rules)
    {
        write(rules);
        return views(rules);
    }

    private void write(List<AgentRule> rules)
    {
        try {
            store.put(SETTINGS_KEY, mapper.writeValueAsString(rules));
            revision.incrementAndGet();
        }
        catch (JsonProcessingException failure) {
            throw new IllegalStateException("Rules could not be encoded", failure);
        }
    }

    /** The user's own rules as they saved them, then the built-in ones. */
    private List<AgentRuleView> views(List<AgentRule> rules)
    {
        return rules.stream().sorted(Comparator.comparing(rule -> BuiltInRules.is(rule.id()))).map(rule -> AgentRuleView.of(rule, record(rule))).collect(toImmutableList());
    }

    private List<RuleRun> record(AgentRule rule)
    {
        return runs.findByRule(rule.id()).stream().filter(run -> !run.occurredAt().isBefore(rule.recordSince())).collect(toImmutableList());
    }

    private List<AgentRule> decode(String json)
    {
        try {
            return ImmutableList.copyOf(mapper.readValue(json, RULE_LIST));
        }
        catch (JsonProcessingException | IllegalArgumentException failure) {
            throw new IllegalStateException("Saved rules could not be read", failure);
        }
    }
}
