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
package com.bytequay.agent.core.impl;

import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.AgentPermissionScope;
import com.bytequay.agent.spi.AgentSessionContext;
import com.bytequay.agent.spi.SessionAccess;
import com.google.common.collect.ImmutableMap;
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
            AgentSessionContext context = new AgentSessionContext("task-1", Path.of("/work/task-1"), Path.of("/runtime/task-1"), Path.of("/runtime/task-1/provider"),
                    AgentPermissionPolicy.AUTO, Optional.empty(), (request, timeout) -> new CompletableFuture<>(), Optional.empty(), Optional.empty(),
                    access, Optional.empty(), "");

            TaskSessions.SessionPlan plan = TaskSessions.plan(context, ImmutableMap.of("HOME", "/Users/someone"));

            assertThat(plan.options().deniedReads()).as(access.name())
                    .contains(Path.of("/Users/someone" + AgentPermissionScope.CREDENTIAL_KEY.substring(1)));
        }
    }
}
