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

import com.google.common.collect.ImmutableList;
import com.google.common.collect.Lists;
import io.github.shiftinglabs.codej.Agent;
import io.github.shiftinglabs.codej.Limits;
import io.github.shiftinglabs.shifting.agent.spi.AgentLaneId;
import io.github.shiftinglabs.shifting.app.agent.runtime.DeepSeekAgent;
import io.github.shiftinglabs.shifting.app.agent.runtime.DeepSeekAgents;
import io.github.shiftinglabs.shifting.app.agent.runtime.LaneAgents;
import io.github.shiftinglabs.shifting.core.domain.ModelApiKey;
import io.github.shiftinglabs.shifting.core.domain.UsageReading;
import io.github.shiftinglabs.shifting.core.store.ModelApiKeyStore;
import io.github.shiftinglabs.shifting.core.store.UsageReadingStore;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestProviderUsageService
{
    private static final UsageReadingStore NO_READINGS = mock(UsageReadingStore.class);

    @Test
    void isolatesAccountCachesAndDoesNotServeRemovedAccounts()
    {
        LaneAgents lanes = mock(LaneAgents.class);
        ClaudeAccounts accounts = mock(ClaudeAccounts.class);
        ClaudeAccount work = new ClaudeAccount("11111111-1111-4111-8111-111111111111", "Work", Optional.empty(), Optional.empty(), Optional.empty());
        when(accounts.list()).thenReturn(ImmutableList.of(work));
        Agent codex = mock(Agent.class);
        Agent claude = mock(Agent.class);
        when(lanes.require(AgentLaneId.CODEX_CLI)).thenReturn(codex);
        when(lanes.require(work.laneId())).thenReturn(claude);
        when(codex.limits()).thenReturn(new Limits(Optional.of("pro"), ImmutableList.of(), Optional.empty()));
        when(claude.limits()).thenReturn(new Limits(Optional.of("enterprise"), ImmutableList.of(), Optional.empty()));
        ProviderUsageService service = new ProviderUsageService(lanes, accounts, mock(CodexAccounts.class), mock(ModelApiKeyStore.class), NO_READINGS, Clock.systemUTC());
        assertThat(service.usage("codex").plan()).contains("pro");
        assertThat(service.usage(work.laneId().value()).plan()).contains("enterprise");
        service.usage("codex");
        verify(codex, times(1)).limits();
        when(accounts.list()).thenReturn(ImmutableList.of());
        assertThatThrownBy(() -> service.usage(work.laneId().value())).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void failuresAreCachedAndRawDiagnosticsDoNotReachTheUi()
    {
        LaneAgents lanes = mock(LaneAgents.class);
        ClaudeAccounts accounts = mock(ClaudeAccounts.class);
        when(accounts.list()).thenReturn(ImmutableList.of());
        Agent driver = mock(Agent.class);
        when(lanes.require(AgentLaneId.CODEX_CLI)).thenReturn(driver);
        when(driver.limits()).thenThrow(new IllegalStateException("sensitive provider diagnostic"));
        ProviderUsageService service = new ProviderUsageService(lanes, accounts, mock(CodexAccounts.class), mock(ModelApiKeyStore.class), NO_READINGS, Clock.systemUTC());
        assertThat(service.usage("codex").message().orElseThrow()).doesNotContain("sensitive");
        assertThat(service.usage("codex").windows()).isEmpty();
        verify(driver, times(1)).limits();
    }

    @Test
    void routesDeepSeekBalanceToItsOwnKeyLaneAndCachesByAccount()
    {
        LaneAgents lanes = mock(LaneAgents.class);
        ModelApiKeyStore keys = mock(ModelApiKeyStore.class);
        ModelApiKey key = new ModelApiKey("11111111-1111-4111-8111-111111111111", "ds-001", "DeepSeek", "masked", Instant.now());
        when(keys.findAll()).thenReturn(ImmutableList.of(key));
        when(keys.findById(key.id())).thenReturn(Optional.of(key));
        AgentLaneId lane = new AgentLaneId("deepseek-key-" + key.id());
        Agent driver = mock(Agent.class);
        when(lanes.require(lane)).thenReturn(driver);
        when(driver.limits()).thenReturn(new Limits(Optional.empty(), ImmutableList.of(), Optional.of("Available balance: USD 12.34.")));
        ProviderUsageService service = new ProviderUsageService(lanes, mock(ClaudeAccounts.class), mock(CodexAccounts.class), keys, NO_READINGS, Clock.systemUTC());
        String accountId = "api-key-" + key.id();
        var usage = service.usage(accountId);
        assertThat(usage.accountId()).isEqualTo(accountId);
        assertThat(usage.message()).contains("Available balance: USD 12.34.");
        assertThat(usage.windows()).isEmpty();
        assertThat(service.usage(accountId)).isSameAs(usage);
        verify(driver, times(1)).limits();
        verify(lanes, never()).require(AgentLaneId.CODEX_CLI);
        when(keys.findAll()).thenReturn(ImmutableList.of());
        assertThatThrownBy(() -> service.usage(accountId)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void returnsADeepSeekKeysBalanceAsAmounts()
    {
        LaneAgents lanes = mock(LaneAgents.class);
        ModelApiKeyStore keys = mock(ModelApiKeyStore.class);
        ModelApiKey key = new ModelApiKey("11111111-1111-4111-8111-111111111111", "ds-001", "DeepSeek", "masked", Instant.now());
        when(keys.findAll()).thenReturn(ImmutableList.of(key));
        when(keys.findById(key.id())).thenReturn(Optional.of(key));
        AgentLaneId lane = new AgentLaneId("deepseek-key-" + key.id());
        DeepSeekAgent deepSeek = DeepSeekAgents.answering(lane, """
                {"is_available":true,"balance_infos":[{"currency":"USD","total_balance":"12.3456"}]}
                """);
        when(lanes.require(lane)).thenReturn(deepSeek);

        ProviderUsageService.Usage usage = new ProviderUsageService(lanes, mock(ClaudeAccounts.class), mock(CodexAccounts.class), keys, NO_READINGS, Clock.systemUTC())
                .usage("api-key-" + key.id());

        assertThat(usage.balances()).containsExactly(new DeepSeekAgent.Money(new BigDecimal("12.3456"), "USD"));
        assertThat(usage.message()).isEmpty();
        assertThat(usage.windows()).isEmpty();
    }

    @Test
    void listsApiAliasesWithoutReadingSecretsAndLeavesUnsupportedKeysUnavailable()
    {
        LaneAgents lanes = mock(LaneAgents.class);
        ClaudeAccounts accounts = mock(ClaudeAccounts.class);
        ModelApiKeyStore keys = mock(ModelApiKeyStore.class);
        when(accounts.list()).thenReturn(ImmutableList.of());
        Instant created = Instant.parse("2026-01-01T00:00:00Z");
        ModelApiKey deepSeek = new ModelApiKey("11111111-1111-4111-8111-111111111111", "ds-001", "DeepSeek", "masked hint", created);
        ModelApiKey openAi = new ModelApiKey("22222222-2222-4222-8222-222222222222", "Work.OpenAI_2", "OpenAI", "masked hint", created);
        when(keys.findAll()).thenReturn(ImmutableList.of(deepSeek, openAi));
        when(keys.findById(openAi.id())).thenReturn(Optional.of(openAi));
        ProviderUsageService service = new ProviderUsageService(lanes, accounts, mock(CodexAccounts.class), keys, NO_READINGS, Clock.systemUTC());
        assertThat(service.accounts()).containsExactly(
                new ProviderUsageService.Account("codex", "Codex"),
                new ProviderUsageService.Account("claude", "Claude"),
                new ProviderUsageService.Account("api-key-" + deepSeek.id(), "DeepSeek · ds-001"),
                new ProviderUsageService.Account("api-key-" + openAi.id(), "OpenAI · Work.OpenAI_2"));
        var usage = service.usage("api-key-" + openAi.id());
        assertThat(usage.accountId()).isEqualTo("api-key-" + openAi.id());
        assertThat(usage.windows()).isEmpty();
        assertThat(usage.message().orElseThrow()).contains("API-key account");
        verify(keys, never()).findSecretById(anyString());
        verifyNoInteractions(lanes);

        ModelApiKey replacement = new ModelApiKey("33333333-3333-4333-8333-333333333333", "ds-001", "DeepSeek", "new hint", created);
        when(keys.findAll()).thenReturn(ImmutableList.of(replacement));
        assertThatThrownBy(() -> service.usage("api-key-" + deepSeek.id())).isInstanceOf(IllegalArgumentException.class);
        assertThat(service.usage("api-key-" + replacement.id()).accountId()).isEqualTo("api-key-" + replacement.id());
    }

    @Test
    void keepsEveryReadAndReturnsEachLimitsReadingsSinceItStarted()
    {
        Instant start = Instant.parse("2026-12-06T08:00:00Z");
        MemoryReadings readings = new MemoryReadings();
        readings.save(ImmutableList.of(new UsageReading("codex", "five_hour", 90, start.minusSeconds(600))), start.minusSeconds(86_400));
        LaneAgents lanes = mock(LaneAgents.class);
        ClaudeAccounts accounts = mock(ClaudeAccounts.class);
        when(accounts.list()).thenReturn(ImmutableList.of());
        Agent codex = mock(Agent.class);
        when(lanes.require(AgentLaneId.CODEX_CLI)).thenReturn(codex);
        Limits.Window first = new Limits.Window("five_hour", "5-hour", 20, Optional.of(start), Optional.of(start.plusSeconds(5 * 3_600)), Optional.empty());
        Limits.Window weekly = new Limits.Window("weekly", "Weekly", 4, Optional.empty(), Optional.empty(), Optional.empty());
        when(codex.limits()).thenReturn(new Limits(Optional.of("pro"), ImmutableList.of(first, weekly), Optional.empty()));
        Instant firstRead = start.plusSeconds(3_600);
        CodexAccounts codexAccounts = mock(CodexAccounts.class);
        ModelApiKeyStore keys = mock(ModelApiKeyStore.class);
        new ProviderUsageService(lanes, accounts, codexAccounts, keys, readings, Clock.fixed(firstRead, ZoneOffset.UTC)).usage("codex");

        Limits.Window later = new Limits.Window("five_hour", "5-hour", 35.5, first.startsAt(), first.resetsAt(), Optional.empty());
        when(codex.limits()).thenReturn(new Limits(Optional.of("pro"), ImmutableList.of(later, weekly), Optional.empty()));
        Instant secondRead = start.plusSeconds(7_200);
        ProviderUsageService.Usage usage = new ProviderUsageService(lanes, accounts, codexAccounts, keys, readings, Clock.fixed(secondRead, ZoneOffset.UTC)).usage("codex");

        assertThat(usage.checkedAt()).isEqualTo(secondRead);
        assertThat(usage.windows().get(0).usedPercent()).isEqualTo(35.5);
        assertThat(usage.windows().get(0).readings()).containsExactly(new ProviderUsageService.Reading(firstRead, 20), new ProviderUsageService.Reading(secondRead, 35.5));
        // Without a start there is no span to place readings on, though they are still kept.
        assertThat(usage.windows().get(1).readings()).isEmpty();
        assertThat(readings.forAccount("codex", start.minusSeconds(86_400))).hasSize(5);
    }

    @Test
    void thinsALimitsReadingsToOnePerSlotOfItsSpan()
    {
        Instant start = Instant.parse("2026-12-06T00:00:00Z");
        Instant reset = start.plusSeconds(96 * 60);
        MemoryReadings readings = new MemoryReadings();
        // Two readings a minute for the first hour: 120 of them over 60 one-minute slots.
        readings.save(IntStream.range(0, 120).mapToObj(index -> new UsageReading("codex", "five_hour", index / 4.0, start.plusSeconds(index * 30L)))
                .collect(toImmutableList()), start.minusSeconds(86_400));
        LaneAgents lanes = mock(LaneAgents.class);
        ClaudeAccounts accounts = mock(ClaudeAccounts.class);
        when(accounts.list()).thenReturn(ImmutableList.of());
        Agent codex = mock(Agent.class);
        when(lanes.require(AgentLaneId.CODEX_CLI)).thenReturn(codex);
        when(codex.limits()).thenReturn(new Limits(Optional.empty(), ImmutableList.of(
                new Limits.Window("five_hour", "5-hour", 30, Optional.of(start), Optional.of(reset), Optional.empty())), Optional.empty()));
        Instant now = start.plusSeconds(3_600);

        List<ProviderUsageService.Reading> kept = new ProviderUsageService(lanes, accounts, mock(CodexAccounts.class), mock(ModelApiKeyStore.class), readings,
                Clock.fixed(now, ZoneOffset.UTC)).usage("codex").windows().get(0).readings();

        // One per minute-long slot, the newest in each; the read just made fills the slot at the hour.
        assertThat(kept).hasSize(61);
        assertThat(kept.get(0)).isEqualTo(new ProviderUsageService.Reading(start.plusSeconds(30), 0.25));
        assertThat(kept.get(60)).isEqualTo(new ProviderUsageService.Reading(now, 30));
    }

    @Test
    void readsOnlySubscriptionAccountsInTheBackground()
    {
        LaneAgents lanes = mock(LaneAgents.class);
        ClaudeAccounts accounts = mock(ClaudeAccounts.class);
        when(accounts.list()).thenReturn(ImmutableList.of());
        ModelApiKeyStore keys = mock(ModelApiKeyStore.class);
        ModelApiKey deepSeek = new ModelApiKey("11111111-1111-4111-8111-111111111111", "ds-001", "DeepSeek", "masked", Instant.now());
        when(keys.findAll()).thenReturn(ImmutableList.of(deepSeek));
        Agent codex = mock(Agent.class);
        Agent claude = mock(Agent.class);
        when(lanes.require(AgentLaneId.CODEX_CLI)).thenReturn(codex);
        when(lanes.require(AgentLaneId.CLAUDE_CLI)).thenReturn(claude);
        when(codex.limits()).thenReturn(new Limits(Optional.empty(), ImmutableList.of(), Optional.empty()));
        when(claude.limits()).thenReturn(new Limits(Optional.empty(), ImmutableList.of(), Optional.empty()));

        new ProviderUsageService(lanes, accounts, mock(CodexAccounts.class), keys, NO_READINGS, Clock.systemUTC()).readLimits();

        verify(codex).limits();
        verify(claude).limits();
        verify(lanes, never()).require(new AgentLaneId("deepseek-key-" + deepSeek.id()));
    }

    private static final class MemoryReadings
            implements UsageReadingStore
    {
        private final List<UsageReading> saved = Lists.newArrayList();

        @Override
        public void save(List<UsageReading> readings, Instant keepSince)
        {
            saved.addAll(readings);
            saved.removeIf(reading -> reading.readAt().isBefore(keepSince));
        }

        @Override
        public List<UsageReading> forAccount(String accountId, Instant since)
        {
            return saved.stream().filter(reading -> reading.accountId().equals(accountId) && !reading.readAt().isBefore(since)).collect(toImmutableList());
        }
    }
}
