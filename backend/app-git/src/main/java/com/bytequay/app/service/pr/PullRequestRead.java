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
package com.bytequay.app.service.pr;

import com.bytequay.app.service.hosting.HostingReadSession;
import com.bytequay.core.domain.PullRequestRef;
import com.bytequay.core.hosting.HostingCacheTarget;
import com.bytequay.core.hosting.HostingRepository;
import com.bytequay.core.hosting.HostingTarget;
import com.google.common.util.concurrent.Striped;

import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;

import static com.bytequay.app.utils.Locks.withLock;
import static com.bytequay.core.domain.Checks.checkText;
import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/** One account and retained repository selected for the entire request read. */
public record PullRequestRead(HostingReadSession session, HostingRepository repository, int number, String login)
{
    private static final Striped<Lock> SNAPSHOT_LOCKS = Striped.lazyWeakLock(1024);
    public PullRequestRead
    {
        requireNonNull(session, "session is null");
        requireNonNull(repository, "repository is null");
        checkArgument(number > 0, "number must be positive");
        checkText(login, "login");
        checkArgument(repository.instanceId() == session.access().instanceId().orElseThrow(), "Repository belongs to another hosting instance");
    }

    public HostingTarget target()
    {
        return new HostingTarget(session.access(), repository);
    }

    public String scope()
    {
        return session.cacheScope() + ":" + repository.id();
    }

    static String scope(HostingCacheTarget target)
    {
        return target.accountId() + ":" + target.credentialScope() + ":" + target.repositoryId();
    }

    <T> T withSnapshot(Supplier<T> action)
    {
        return withSnapshot(repository.id(), number, action);
    }

    static <T> T withSnapshot(long repositoryId, int number, Supplier<T> action)
    {
        // The remote groups share one stored row, so every credential for this PR must use the same lock.
        return withLock(SNAPSHOT_LOCKS.get(new SnapshotKey(repositoryId, number)), action);
    }

    private record SnapshotKey(long repositoryId, int number) {}

    public PullRequestRef ref()
    {
        int slash = repository.fullPath().lastIndexOf('/');
        return PullRequestRef.of(repository.fullPath().substring(0, slash), repository.fullPath().substring(slash + 1), number);
    }
}
