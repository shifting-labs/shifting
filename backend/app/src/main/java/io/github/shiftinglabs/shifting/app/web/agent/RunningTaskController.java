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
package io.github.shiftinglabs.shifting.app.web.agent;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.agent.core.TaskId;
import io.github.shiftinglabs.shifting.app.agent.RunningTask;
import io.github.shiftinglabs.shifting.app.agent.RunningTaskReader;
import io.github.shiftinglabs.shifting.app.service.settings.AppSettingsService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static java.util.Objects.requireNonNull;

@RestController
public class RunningTaskController
{
    private final RunningTaskReader tasks;
    private final AppSettingsService settings;

    public RunningTaskController(RunningTaskReader tasks, AppSettingsService settings)
    {
        this.tasks = requireNonNull(tasks, "tasks is null");
        this.settings = requireNonNull(settings, "settings is null");
    }

    /** A pinned task ID or pull request (repository#number) includes the linked task group whatever its age. */
    @GetMapping("/agent/tasks/running")
    public List<RunningTask> current(@RequestParam(required = false) Optional<List<String>> pinned, @RequestParam(required = false) Optional<List<String>> pull)
    {
        List<String> ids = pinned.orElse(ImmutableList.of());
        checkArgument(ids.size() <= 200, "Too many pinned tasks");
        ids.forEach(TaskId::valueOf);
        List<String> pulls = pull.orElse(ImmutableList.of());
        checkArgument(pulls.size() <= 200, "Too many pinned pull requests");
        return tasks.current(ImmutableSet.copyOf(ids), pulls.stream().map(key -> key.toLowerCase(Locale.ROOT)).collect(toImmutableSet()),
                Duration.ofDays(settings.preferences().focusWindowDays()));
    }
}
