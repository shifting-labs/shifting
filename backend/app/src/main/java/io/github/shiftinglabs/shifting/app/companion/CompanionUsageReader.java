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

import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService;
import io.github.shiftinglabs.shifting.app.service.settings.TokenUsageService;
import io.github.shiftinglabs.shifting.app.service.settings.TokenUsageService.TokenUsage;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

/** The phone's Usage page: every account's limits and balance as the Mac popover shows them, and this Mac's tokens in the phone's own time zone. */
@Service
public class CompanionUsageReader
{
    private final ProviderUsageService usage;
    private final TokenUsageService tokens;
    private final Clock clock;

    public CompanionUsageReader(ProviderUsageService usage, TokenUsageService tokens, Clock clock)
    {
        this.usage = requireNonNull(usage, "usage is null");
        this.tokens = requireNonNull(tokens, "tokens is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Usage usage(ZoneId zone)
    {
        List<Account> accounts = usage.accounts().stream()
                .map(account -> new Account(account.id(), account.label(), usage.usage(account.id())))
                .collect(toImmutableList());
        return new Usage(1, clock.millis(), accounts, tokens.tokens(zone), false);
    }

    public record Usage(int version, long generatedAt, List<Account> accounts, TokenUsage tokens, boolean truncated) {}

    /**
     * One account and its usage.
     *
     * @param id names the account's provider for its mark, as the Mac's popover reads it
     */
    public record Account(String id, String label, ProviderUsageService.Usage usage) {}
}
