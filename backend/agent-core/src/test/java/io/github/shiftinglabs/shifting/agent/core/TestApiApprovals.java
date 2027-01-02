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
package io.github.shiftinglabs.shifting.agent.core;

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.codej.Approval;
import io.github.shiftinglabs.codej.Decision;
import io.github.shiftinglabs.codej.Source;
import io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.ALLOW_ONCE;
import static io.github.shiftinglabs.shifting.agent.spi.ProviderApprovalRequest.Decision.DENY;
import static org.assertj.core.api.Assertions.assertThat;

class TestApiApprovals
{
    @Test
    void nobodyAllowsAToolCallWhoseArgumentsWereCut()
    {
        String whole = "{\"body\":\"" + "x".repeat(20_000) + "\"}";
        assertThat(request(whole).availableDecisions()).containsExactly(ALLOW_ONCE, DENY);
        ProviderApprovalRequest cut = request(whole.substring(0, 16 * 1024));
        assertThat(cut.availableDecisions()).containsExactly(DENY);
        assertThat(cut.detail()).endsWith("This is too long to show whole, so it can't be allowed.");
    }

    private static ProviderApprovalRequest request(String arguments)
    {
        return ApiApprovals.request(new Approval.ToolUse(Source.root(), "Allow Claude mcp__web__post", ImmutableSet.of(Decision.Kind.ALLOW_ONCE, Decision.Kind.DENY),
                "mcp__web__post", arguments), Instant.EPOCH);
    }
}
