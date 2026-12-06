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
        TokenUsageService.TokenUsage counted = new TokenUsageService.TokenUsage(ImmutableList.of(), ImmutableList.of(), ImmutableList.of());
        when(tokens.tokens(SHANGHAI)).thenReturn(counted);

        CompanionUsageReader.Usage answer = new CompanionUsageReader(usage, tokens, Clock.fixed(now, ZoneOffset.UTC)).usage(SHANGHAI);

        assertThat(answer).isEqualTo(new CompanionUsageReader.Usage(1, now.toEpochMilli(), ImmutableList.of(new CompanionUsageReader.Account("codex", "Codex", codex)),
                counted, false));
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
