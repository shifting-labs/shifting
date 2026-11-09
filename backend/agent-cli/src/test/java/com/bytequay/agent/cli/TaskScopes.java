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
package com.bytequay.agent.cli;

import com.bytequay.agent.spi.AgentPermissionPolicy;
import com.bytequay.agent.spi.AgentPermissionScope;
import com.bytequay.agent.spi.AgentSessionContext;
import com.bytequay.agent.spi.SessionAccess;
import com.google.common.collect.ImmutableList;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/** The settings ByteQuay's turn service gives a task session, for driver tests that read them. */
public final class TaskScopes
{
    private TaskScopes() {}

    public static AgentPermissionScope of(AgentPermissionPolicy policy, SessionAccess access, boolean review, boolean publicationProtected)
    {
        boolean full = access == SessionAccess.FULL;
        return new AgentPermissionScope(policy, access, review, publicationProtected)
                .withNetwork(full && policy != AgentPermissionPolicy.CHERRY_PICK)
                .withWebSearch(full && !policy.unattended())
                .withNoSubagents(policy.unattended())
                .withApproveEveryCommand(policy == AgentPermissionPolicy.CHERRY_PICK)
                .withFixedSandbox(policy == AgentPermissionPolicy.CI_AUTOFIX);
    }

    /** This context with the settings ByteQuay gives its scope. */
    public static AgentSessionContext of(AgentSessionContext context)
    {
        return context.withTaskScope(of(context.permissionPolicy(), context.access(), context.review(), context.publicationProtected()), context.asksUser());
    }

    /** This context as ByteQuay gives it, whose builds may fill the caches under {@code home} when they may download. */
    public static AgentSessionContext of(AgentSessionContext context, Path home)
    {
        AgentSessionContext task = of(context);
        return task.scope().network() ? task.withTaskScope(task.scope().withWritableRoots(buildCaches(home)), task.asksUser()) : task;
    }

    /** The build caches ByteQuay lists under {@code home}. */
    public static List<Path> buildCaches(Path home)
    {
        try {
            ImmutableList.Builder<Path> caches = ImmutableList.builder();
            for (String cache : ImmutableList.of(".m2", ".gradle", ".npm")) {
                caches.add(Files.createDirectories(home.resolve(cache)).toRealPath());
            }
            return caches.build();
        }
        catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
    }
}
