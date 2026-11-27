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

import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalText;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;

/**
 * The exact user-activated rule revision that authorized one action.
 *
 * @param reason why it covered this action, which the Assistant's own decisions for the user give in one sentence
 */
public record RuleAuthorization(String ruleId, String ruleName, long ruleVersion, Optional<String> reason)
{
    public RuleAuthorization
    {
        checkText(ruleId, "ruleId");
        checkText(ruleName, "ruleName");
        checkArgument(ruleVersion >= 0, "ruleVersion is negative");
        checkOptionalText(reason, "reason");
    }

    public RuleAuthorization(String ruleId, String ruleName, long ruleVersion)
    {
        this(ruleId, ruleName, ruleVersion, Optional.empty());
    }
}
