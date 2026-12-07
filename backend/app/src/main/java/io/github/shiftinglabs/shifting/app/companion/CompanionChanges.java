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

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.agent.core.AgentEventListener;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.assistant.AssistantListener;
import org.springframework.boot.web.context.WebServerGracefulShutdownLifecycle;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.async.DeferredResult;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Tells the desktop's iPhone transport that something a phone shows may have changed, so it sends it at once instead of on a timer.
 * Hints only: which kind changed, never what. The desktop reads the content through the usual routes.
 */
@Component
public class CompanionChanges
        implements AgentEventListener, AssistantListener, SmartLifecycle
{
    /** Each field is the version at which that kind last changed; a value differing from the caller's last one means "look again". */
    public record Changes(long version, long tasks, long requests) {}

    public enum Kind
    {
        TASKS, REQUESTS
    }

    private final List<DeferredResult<Changes>> waiting = new ArrayList<>();
    private Changes current = new Changes(0, 0, 0);
    private boolean running;

    @Override
    public void appended(TaskId taskId)
    {
        changed(Kind.TASKS);
    }

    /** The Assistant's conversations count as tasks: a phone watching one reads it again. */
    @Override
    public void conversationChanged()
    {
        changed(Kind.TASKS);
    }

    public void changed(Kind kind)
    {
        List<DeferredResult<Changes>> ready;
        Changes now;
        synchronized (this) {
            long version = current.version() + 1;
            current = switch (kind) {
                case TASKS -> new Changes(version, version, current.requests());
                case REQUESTS -> new Changes(version, current.tasks(), version);
            };
            now = current;
            ready = ImmutableList.copyOf(waiting);
            waiting.clear();
        }
        ready.forEach(result -> result.setResult(now));
    }

    /**
     * Answers at once unless `after` is the current version, so a caller that saw a version from before a restart still looks again; otherwise
     * answers at the next change or after `timeout` with nothing new.
     */
    public DeferredResult<Changes> after(long after, Duration timeout)
    {
        synchronized (this) {
            DeferredResult<Changes> result = new DeferredResult<>(timeout.toMillis(), current);
            if (after != current.version() || !running) {
                result.setResult(current);
                return result;
            }
            waiting.add(result);
            result.onCompletion(() -> {
                synchronized (this) {
                    waiting.remove(result);
                }
            });
            return result;
        }
    }

    @Override
    public synchronized void start()
    {
        running = true;
    }

    /** Graceful shutdown waits for open requests, so the waiting ones end first. */
    @Override
    public void stop()
    {
        List<DeferredResult<Changes>> ready;
        Changes now;
        synchronized (this) {
            running = false;
            now = current;
            ready = ImmutableList.copyOf(waiting);
            waiting.clear();
        }
        ready.forEach(result -> result.setResult(now));
    }

    @Override
    public synchronized boolean isRunning()
    {
        return running;
    }

    @Override
    public int getPhase()
    {
        // A higher phase stops earlier, so these end before graceful shutdown starts waiting for them.
        return WebServerGracefulShutdownLifecycle.SMART_LIFECYCLE_PHASE + 1;
    }
}
