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
package io.github.shiftinglabs.shifting.app.companion;

import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.companion.CompanionChanges.Changes;
import org.junit.jupiter.api.Test;
import org.springframework.web.context.request.async.DeferredResult;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class TestCompanionChanges
{
    private static final Duration WAIT = Duration.ofSeconds(25);

    @Test
    void waitsForTheNextChangeAndNamesItsKind()
    {
        CompanionChanges changes = new CompanionChanges();
        changes.start();
        DeferredResult<Changes> waiting = changes.after(0, WAIT);
        assertThat(waiting.hasResult()).isFalse();

        changes.appended(TaskId.random());
        assertThat(waiting.getResult()).isEqualTo(new Changes(1, 1, 0));

        DeferredResult<Changes> next = changes.after(1, WAIT);
        changes.changed(CompanionChanges.Kind.REQUESTS);
        assertThat(next.getResult()).isEqualTo(new Changes(2, 1, 2));
    }

    @Test
    void aVersionFromBeforeARestartAnswersAtOnce()
    {
        CompanionChanges changes = new CompanionChanges();
        changes.start();
        assertThat(changes.after(41, WAIT).getResult()).isEqualTo(new Changes(0, 0, 0));
    }

    @Test
    void stoppingAnswersEveryWaitingCallSoShutdownNeverWaitsForThem()
    {
        CompanionChanges changes = new CompanionChanges();
        changes.start();
        DeferredResult<Changes> waiting = changes.after(0, WAIT);
        changes.stop();
        assertThat(waiting.getResult()).isEqualTo(new Changes(0, 0, 0));
        assertThat(changes.after(0, WAIT).hasResult()).isTrue();
    }
}
