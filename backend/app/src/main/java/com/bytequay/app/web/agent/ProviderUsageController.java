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
package com.bytequay.app.web.agent;

import com.bytequay.app.service.settings.ProviderUsageService;
import com.bytequay.app.service.settings.ProviderUsageService.Account;
import com.bytequay.app.service.settings.ProviderUsageService.Usage;
import com.bytequay.app.service.settings.TokenActivityService;
import com.bytequay.app.service.settings.TokenActivityService.TokenActivity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/agent/usage")
public class ProviderUsageController
{
    private final ProviderUsageService usage;
    private final TokenActivityService tokens;

    public ProviderUsageController(ProviderUsageService usage, TokenActivityService tokens)
    {
        this.usage = requireNonNull(usage, "usage is null");
        this.tokens = requireNonNull(tokens, "tokens is null");
    }

    @GetMapping
    public List<Account> accounts()
    {
        return usage.accounts();
    }

    @GetMapping("/tokens")
    public TokenActivity tokens()
    {
        return tokens.activity();
    }

    @GetMapping("/{accountId}")
    public Usage usage(@PathVariable String accountId)
    {
        return usage.usage(accountId);
    }
}
