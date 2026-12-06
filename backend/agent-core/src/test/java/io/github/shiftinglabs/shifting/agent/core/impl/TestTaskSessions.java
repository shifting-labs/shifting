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
package io.github.shiftinglabs.shifting.agent.core.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionPolicy;
import io.github.shiftinglabs.shifting.agent.spi.AgentPermissionScope;
import io.github.shiftinglabs.shifting.agent.spi.SessionAccess;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;

final class TestTaskSessions
{
    @Test
    void noSessionMayReadTheKeyThatOpensEverySavedCredential()
    {
        for (SessionAccess access : SessionAccess.values()) {
            AgentSessionContext context = new AgentSessionContext(Path.of("/work/task-1"), new AgentPermissionScope(AgentPermissionPolicy.AUTO, access, false),
                    (request, timeout) -> new CompletableFuture<>(), Optional.empty(), Optional.empty(), Optional.empty(), "", ImmutableList.of(), false, ImmutableList.of());

            TaskSessions.SessionPlan plan = TaskSessions.plan(context, ImmutableMap.of("HOME", "/Users/someone"));

            assertThat(plan.options().deniedReads()).as(access.name())
                    .contains(Path.of("/Users/someone" + AgentPermissionScope.CREDENTIAL_KEY.substring(1)));
        }
    }
}
