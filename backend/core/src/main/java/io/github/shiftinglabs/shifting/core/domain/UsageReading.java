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
package io.github.shiftinglabs.shifting.core.domain;

import java.time.Instant;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * One read of an account's usage limit, kept so the limit's use can be drawn over its current span.
 *
 * @param accountId the usage account, such as "codex" or "claude-account-…"
 * @param windowId the provider's id for the limit, such as "five_hour"
 */
public record UsageReading(String accountId, String windowId, double usedPercent, Instant readAt)
{
    public UsageReading
    {
        checkText(accountId, "accountId", 200);
        checkText(windowId, "windowId", 200);
        checkArgument(Double.isFinite(usedPercent) && usedPercent >= 0, "usedPercent is invalid: %s", usedPercent);
        requireNonNull(readAt, "readAt is null");
    }
}
