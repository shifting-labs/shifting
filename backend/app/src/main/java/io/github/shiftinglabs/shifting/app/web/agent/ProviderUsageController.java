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
package io.github.shiftinglabs.shifting.app.web.agent;

import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService;
import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService.Account;
import io.github.shiftinglabs.shifting.app.service.settings.ProviderUsageService.Usage;
import io.github.shiftinglabs.shifting.app.service.settings.TokenUsageService;
import io.github.shiftinglabs.shifting.app.service.settings.TokenUsageService.TokenUsage;
import org.springframework.http.HttpStatusCode;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.List;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent/usage")
public class ProviderUsageController
{
    private final ProviderUsageService usage;
    private final TokenUsageService tokens;

    public ProviderUsageController(ProviderUsageService usage, TokenUsageService tokens)
    {
        this.usage = requireNonNull(usage, "usage is null");
        this.tokens = requireNonNull(tokens, "tokens is null");
    }

    @GetMapping
    public List<Account> accounts()
    {
        return usage.accounts();
    }

    /** Tokens by the Mac's local days and hours; {@code zone} is its IANA time zone, such as "Asia/Shanghai". */
    @GetMapping("/tokens")
    public TokenUsage tokens(@RequestParam String zone)
    {
        ZoneId local;
        try {
            local = ZoneId.of(zone);
        }
        catch (DateTimeException failure) {
            throw new ResponseStatusException(HttpStatusCode.valueOf(400), "Unknown time zone");
        }
        return tokens.tokens(local);
    }

    @GetMapping("/{accountId}")
    public Usage usage(@PathVariable String accountId)
    {
        return usage.usage(accountId);
    }
}
