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
package io.github.shiftinglabs.shifting.app.process.impl;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;
import com.google.common.util.concurrent.Uninterruptibles;
import io.github.shiftinglabs.shifting.agent.core.LaunchOwnerKind;
import io.github.shiftinglabs.shifting.app.process.ManagedProcess;
import io.github.shiftinglabs.shifting.app.process.ProcessOwner;
import io.github.shiftinglabs.shifting.app.process.ProcessSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

import java.nio.file.Path;
import java.time.Duration;
import java.util.OptionalInt;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@Isolated("Holds every common-pool worker")
class TestDefaultManagedProcess
{
    @TempDir
    private Path worktree;

    @TempDir
    private Path launches;

    @Test
    void reportsTheExitWhileTheCommonPoolIsBusy()
            throws Exception
    {
        int workers = ForkJoinPool.getCommonPoolParallelism();
        CountDownLatch busy = new CountDownLatch(workers);
        CountDownLatch release = new CountDownLatch(1);
        for (int index = 0; index < workers; index++) {
            ForkJoinPool.commonPool().execute(() -> {
                busy.countDown();
                Uninterruptibles.awaitUninterruptibly(release);
            });
        }
        try {
            assertThat(busy.await(5, TimeUnit.SECONDS)).isTrue();
            ProcessSpec spec = new ProcessSpec(
                    new ProcessOwner(LaunchOwnerKind.CLI_PROBE, "test-probe"),
                    ImmutableList.of("/bin/sh", "-c", "exit 0"),
                    worktree,
                    ImmutableMap.of("PATH", "/usr/bin:/bin"),
                    OptionalInt.of(64),
                    64,
                    Duration.ofSeconds(20),
                    Duration.ofMillis(100));
            ManagedProcess process = new DefaultProcessSupervisor(launches, new InMemoryLaunchIntentRecorder()).prepare(spec).start((stream, bytes) -> {});
            CountDownLatch exited = new CountDownLatch(1);
            process.exit().whenComplete((exit, failure) -> exited.countDown());

            // A latch, unlike CompletableFuture.get on a pool thread, never runs queued common-pool work on this thread.
            assertThat(exited.await(10, TimeUnit.SECONDS)).isTrue();
        }
        finally {
            release.countDown();
        }
    }
}
