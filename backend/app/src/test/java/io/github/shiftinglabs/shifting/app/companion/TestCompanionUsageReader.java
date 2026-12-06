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
package io.github.shiftinglabs.shifting.app.companion;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.spi.AgentCapabilities;
import io.github.shiftinglabs.shifting.agent.spi.AgentProviderStatus;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService;
import io.github.shiftinglabs.shifting.app.service.settings.TokenUsageService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TestCompanionUsageReader
{
    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void answersEveryAccountsUsageAndTheTokensInThePhonesZone()
    {
        Instant now = Instant.parse("2026-12-06T10:00:00Z");
        ProviderUsageService usage = mock(ProviderUsageService.class);
        TokenUsageService tokens = mock(TokenUsageService.class);
        ProviderUsageService.Usage codex = new ProviderUsageService.Usage("codex", Optional.of("pro"), ImmutableList.of(), ImmutableList.of(), now, Optional.empty());
        when(usage.accounts()).thenReturn(ImmutableList.of(new ProviderUsageService.Account("codex", "Codex")));
        when(usage.usage("codex")).thenReturn(codex);
        TokenUsageService.TokenUsage counted = new TokenUsageService.TokenUsage(ImmutableList.of("gpt-5.6-codex", "retired-model"), ImmutableList.of(), ImmutableList.of());
        when(tokens.tokens(SHANGHAI)).thenReturn(counted);
        ModelSettingsService models = mock(ModelSettingsService.class);
        ModelSettingsService.ModelOption codexModel = new ModelSettingsService.ModelOption("gpt-5.6-codex", "GPT-5.6-Codex", "", ImmutableList.of(), Optional.empty(),
                ImmutableList.of());
        ModelSettingsService.Provider provider = new ModelSettingsService.Provider("codex", "Codex", Optional.empty(), AgentProviderStatus.Readiness.READY, Optional.empty(), "",
                Optional.empty(), AgentCapabilities.none(), ImmutableList.of(codexModel), "gpt-5.6-codex", "medium");
        when(models.get()).thenReturn(new ModelSettingsService.ModelSettings(ImmutableList.of(), ImmutableList.of(provider), ImmutableList.of(), ImmutableList.of(),
                Optional.empty()));

        CompanionUsageReader.Usage answer = new CompanionUsageReader(usage, tokens, models, Clock.fixed(now, ZoneOffset.UTC)).usage(SHANGHAI);

        // A model the catalog no longer lists keeps its id as its name.
        assertThat(answer).isEqualTo(new CompanionUsageReader.Usage(1, now.toEpochMilli(), ImmutableList.of(new CompanionUsageReader.Account("codex", "Codex", codex)),
                counted, ImmutableList.of("GPT-5.6-Codex", "retired-model"), false));
    }

    @Test
    void needsAPairedPhoneAndAKnownZone()
    {
        CompanionPairingService pairing = mock(CompanionPairingService.class);
        CompanionUsageReader reader = mock(CompanionUsageReader.class);
        CompanionUsageController controller = new CompanionUsageController(pairing, reader);

        assertThatThrownBy(() -> controller.usage("Nowhere/City"))
                .isInstanceOfSatisfying(ResponseStatusException.class, failure -> assertThat(failure.getStatusCode().value()).isEqualTo(400));
        doThrow(new ResponseStatusException(HttpStatus.CONFLICT)).when(pairing).requirePaired();
        assertThatThrownBy(() -> controller.usage("Asia/Shanghai")).isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(reader);
    }
}
