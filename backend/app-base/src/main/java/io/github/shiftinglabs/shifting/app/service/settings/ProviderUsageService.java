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
package io.github.shiftinglabs.shifting.app.service.settings;

import com.google.common.cache.Cache;
import com.google.common.cache.CacheBuilder;
import com.google.common.collect.ImmutableList;
import com.google.common.collect.ListMultimap;
import com.google.common.collect.Maps;
import com.google.common.collect.Multimaps;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.Limits;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.runtime.DeepSeekAgent;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.core.domain.UsageReading;
import io.github.shiftinglabs.shifting.core.store.ModelApiKeyStore;
import io.github.shiftinglabs.shifting.core.store.UsageReadingStore;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.agent.spi.AgentLaneId.DEEPSEEK_KEY_PREFIX;
import static java.util.Objects.requireNonNull;

@Service
public class ProviderUsageService
{
    private static final String API_KEY_PREFIX = "api-key-";
    // A weekly limit's whole span plus a day, so its chart can always start at the beginning.
    private static final Duration KEEP_READINGS = Duration.ofDays(8);
    // Enough for a chart's line, and it keeps a phone's copy of every account's limits small.
    private static final int MAX_READINGS = 96;

    private final LaneAgents lanes;
    private final ClaudeAccounts claudeAccounts;
    private final CodexAccounts codexAccounts;
    private final ModelApiKeyStore apiKeys;
    private final UsageReadingStore readings;
    private final Clock clock;
    private final Cache<AgentLaneId, Usage> cache = CacheBuilder.newBuilder().maximumSize(100).expireAfterWrite(Duration.ofSeconds(60)).build();

    public ProviderUsageService(
            LaneAgents lanes,
            ClaudeAccounts claudeAccounts,
            CodexAccounts codexAccounts,
            ModelApiKeyStore apiKeys,
            UsageReadingStore readings,
            Clock clock)
    {
        this.lanes = requireNonNull(lanes, "lanes is null");
        this.codexAccounts = requireNonNull(codexAccounts, "codexAccounts is null");
        this.claudeAccounts = requireNonNull(claudeAccounts, "claudeAccounts is null");
        this.apiKeys = requireNonNull(apiKeys, "apiKeys is null");
        this.readings = requireNonNull(readings, "readings is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public List<Account> accounts()
    {
        ImmutableList.Builder<Account> result = ImmutableList.builder();
        result.add(new Account("codex", "Codex"), new Account("claude", "Claude"));
        claudeAccounts.list().forEach(account -> result.add(new Account(account.laneId().value(), "Claude · " + account.label())));
        codexAccounts.list().forEach(account -> result.add(new Account(account.laneId().value(), "Codex · " + account.label())));
        apiKeys.findAll().stream()
                .filter(key -> !key.provider().equals(ClaudeAccounts.GATEWAY_TOKEN_PROVIDER) && !key.provider().equals(CodexAccounts.GATEWAY_TOKEN_PROVIDER))
                .forEach(key -> result.add(new Account(API_KEY_PREFIX + key.id(), key.provider() + " · " + key.alias())));
        return result.build();
    }

    public Usage usage(String accountId)
    {
        checkArgument(accounts().stream().anyMatch(account -> account.id().equals(accountId)), "Unknown usage account");
        String laneId = accountId;
        if (accountId.startsWith(API_KEY_PREFIX)) {
            String keyId = accountId.substring(API_KEY_PREFIX.length());
            if (apiKeys.findById(keyId).filter(key -> key.provider().equals("DeepSeek")).isEmpty()) {
                return new Usage(accountId, Optional.empty(), ImmutableList.of(), ImmutableList.of(), clock.instant(),
                        Optional.of("Usage limits aren’t available for this API-key account. Check your provider’s billing dashboard."));
            }
            laneId = DEEPSEEK_KEY_PREFIX + keyId;
        }
        AgentLaneId lane = new AgentLaneId(laneId);
        try {
            // Resolve before consulting the cache so a removed/disabled profile cannot keep serving a previous account's data.
            Agent agent = lanes.require(lane);
            return cache.get(lane, () -> agent instanceof DeepSeekAgent deepSeek ? balance(accountId, deepSeek) : load(accountId, agent));
        }
        catch (ExecutionException | RuntimeException failure) {
            return unavailable(accountId);
        }
    }

    /** Reads each subscription account's limits so their readings build up while the popover is closed; API keys have no limits to draw. */
    public void readLimits()
    {
        accounts().stream().filter(account -> !account.id().startsWith(API_KEY_PREFIX)).forEach(account -> usage(account.id()));
    }

    private Usage load(String accountId, Agent agent)
    {
        Limits quota;
        try {
            quota = agent.limits();
        }
        catch (RuntimeException failure) {
            // Cache failures too: reopening the popover must not hammer an unavailable provider or return its raw diagnostics.
            return unavailable(accountId);
        }
        Optional<String> message = quota.message();
        if (quota.windows().isEmpty() && message.isEmpty()) {
            message = Optional.of("This account does not expose usage limits.");
        }
        Instant now = clock.instant();
        List<UsageReading> read = quota.windows().stream().map(window -> new UsageReading(accountId, window.id(), window.usedPercent(), now)).collect(toImmutableList());
        readings.save(read, now.minus(KEEP_READINGS));
        ListMultimap<String, UsageReading> past = Multimaps.index(readings.forAccount(accountId, now.minus(KEEP_READINGS)), UsageReading::windowId);
        List<Window> windows = quota.windows().stream()
                .map(window -> new Window(window.id(), window.label(), window.usedPercent(), window.startsAt(), window.resetsAt(), window.amount(),
                        window.startsAt().map(start -> since(past.get(window.id()), start, window.resetsAt().orElse(now))).orElse(ImmutableList.of())))
                .collect(toImmutableList());
        return new Usage(accountId, quota.plan(), windows, ImmutableList.of(), now, message);
    }

    private Usage balance(String accountId, DeepSeekAgent agent)
    {
        DeepSeekAgent.Balance balance = agent.balance();
        return new Usage(accountId, Optional.empty(), ImmutableList.of(), balance.amounts(), clock.instant(), balance.message());
    }

    /** The readings since the span began, at most one in each of {@link #MAX_READINGS} equal slots of it: the newest one. */
    private static List<Reading> since(List<UsageReading> readings, Instant start, Instant end)
    {
        long span = Math.max(1, Duration.between(start, end).toMillis());
        Map<Long, Reading> slots = Maps.newLinkedHashMap();
        readings.stream()
                .filter(reading -> !reading.readAt().isBefore(start))
                .forEach(reading -> slots.put(Math.min(MAX_READINGS - 1, Duration.between(start, reading.readAt()).toMillis() * MAX_READINGS / span),
                        new Reading(reading.readAt(), reading.usedPercent())));
        return ImmutableList.copyOf(slots.values());
    }

    private Usage unavailable(String accountId)
    {
        Optional<String> message = Optional.of("Usage unavailable. Check this account in Settings and try again.");
        return new Usage(accountId, Optional.empty(), ImmutableList.of(), ImmutableList.of(), clock.instant(), message);
    }

    public record Account(String id, String label) {}

    /** An account's usage: a subscription's limits, or what an API key has left to spend. */
    public record Usage(
            String accountId,
            Optional<String> plan,
            List<Window> windows,
            List<DeepSeekAgent.Money> balances,
            Instant checkedAt,
            Optional<String> message)
    {
        public Usage
        {
            windows = ImmutableList.copyOf(windows);
            balances = ImmutableList.copyOf(balances);
        }
    }

    /** A limit as the provider reports it, with this app's past reads of it since its current span began. */
    public record Window(
            String id,
            String label,
            double usedPercent,
            Optional<Instant> startsAt,
            Optional<Instant> resetsAt,
            Optional<Limits.Amount> amount,
            List<Reading> readings)
    {
        public Window
        {
            readings = ImmutableList.copyOf(readings);
        }
    }

    public record Reading(Instant at, double usedPercent) {}
}
