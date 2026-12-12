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

import com.google.common.util.concurrent.Futures;
import io.github.shiftinglabs.shifting.app.service.settings.ModelSettingsService;
import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService;
import io.github.shiftinglabs.shifting.app.service.settings.TokenUsageService;
import io.github.shiftinglabs.shifting.app.service.settings.TokenUsageService.TokenUsage;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static java.util.Objects.requireNonNull;

/** The phone's Usage page: every account's limits and balance as the Mac popover shows them, and this Mac's tokens in the phone's own time zone. */
@Service
public class CompanionUsageReader
{
    private final ProviderUsageService usage;
    private final TokenUsageService tokens;
    private final ModelSettingsService models;
    private final Clock clock;

    public CompanionUsageReader(ProviderUsageService usage, TokenUsageService tokens, ModelSettingsService models, Clock clock)
    {
        this.usage = requireNonNull(usage, "usage is null");
        this.tokens = requireNonNull(tokens, "tokens is null");
        this.models = requireNonNull(models, "models is null");
        this.clock = requireNonNull(clock, "clock is null");
    }

    public Usage usage(ZoneId zone)
    {
        List<Account> accounts;
        // An account not read in the last minute asks its provider, a few seconds each, so the phone waits for the slowest rather than for all of them.
        try (ExecutorService readers = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<Account>> reads = usage.accounts().stream()
                    .map(account -> readers.submit(() -> new Account(account.id(), account.label(), usage.usage(account.id()))))
                    .collect(toImmutableList());
            accounts = reads.stream().map(Futures::getUnchecked).collect(toImmutableList());
        }
        TokenUsage counted = tokens.tokens(zone);
        // The phone has no model catalog, so the Mac names each model as its own Settings does.
        Map<String, String> names = models.get().providers().stream()
                .flatMap(provider -> provider.models().stream())
                .collect(toImmutableMap(ModelSettingsService.ModelOption::id, ModelSettingsService.ModelOption::name, (first, second) -> first));
        List<String> modelNames = counted.models().stream().map(id -> names.getOrDefault(id, id)).collect(toImmutableList());
        return new Usage(1, clock.millis(), accounts, counted, modelNames, false);
    }

    /**
     * The Usage page's answer.
     *
     * @param modelNames the display name of each of {@code tokens.models()}, in the same order
     */
    public record Usage(int version, long generatedAt, List<Account> accounts, TokenUsage tokens, List<String> modelNames, boolean truncated) {}

    /**
     * One account and its usage.
     *
     * @param id names the account's provider for its mark, as the Mac's popover reads it
     */
    public record Account(String id, String label, ProviderUsageService.Usage usage) {}
}
