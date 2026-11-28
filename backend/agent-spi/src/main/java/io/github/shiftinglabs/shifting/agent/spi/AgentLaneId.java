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
package io.github.shiftinglabs.shifting.agent.spi;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;

public record AgentLaneId(String value)
{
    public static final AgentLaneId CODEX_CLI = new AgentLaneId("codex");
    public static final AgentLaneId CLAUDE_CLI = new AgentLaneId("claude");
    public static final AgentLaneId ANTIGRAVITY_CLI = new AgentLaneId("antigravity");
    public static final String CODEX_ACCOUNT_PREFIX = "codex-account-";
    public static final String CLAUDE_ACCOUNT_PREFIX = "claude-account-";
    public static final String ANTIGRAVITY_ACCOUNT_PREFIX = "antigravity-account-";
    public static final String DEEPSEEK_KEY_PREFIX = "deepseek-key-";

    public AgentLaneId
    {
        checkText(value, "value");
        checkArgument(value.matches("[a-z0-9]+(?:-[a-z0-9]+)*"), "invalid agent lane ID: " + value);
    }

    @Override
    public String toString()
    {
        return value;
    }

    public boolean usesClaude()
    {
        return equals(CLAUDE_CLI) || value.startsWith(CLAUDE_ACCOUNT_PREFIX);
    }

    public boolean usesAntigravity()
    {
        return equals(ANTIGRAVITY_CLI) || value.startsWith(ANTIGRAVITY_ACCOUNT_PREFIX);
    }

    /** Whether the lane runs on a saved DeepSeek API key. */
    public boolean usesDeepSeekKey()
    {
        return value.startsWith(DEEPSEEK_KEY_PREFIX);
    }
}
