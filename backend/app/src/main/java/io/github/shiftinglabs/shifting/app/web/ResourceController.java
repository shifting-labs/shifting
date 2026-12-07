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
package io.github.shiftinglabs.shifting.app.web;

import io.github.shiftinglabs.shifting.app.resources.ResourceDisk;
import io.github.shiftinglabs.shifting.app.resources.ResourceDiskService;
import io.github.shiftinglabs.shifting.app.resources.ResourceProcessService;
import io.github.shiftinglabs.shifting.app.resources.ResourceProcesses;
import io.github.shiftinglabs.shifting.app.resources.ScreenTimeService;
import io.github.shiftinglabs.shifting.core.domain.TaskScreenTime;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static java.util.Objects.requireNonNull;

/** What each task uses on this Mac, for the Resources page. */
@RestController
@RequestMapping("/api/resources")
public class ResourceController
{
    private final ResourceProcessService processes;
    private final ResourceDiskService disk;
    private final ScreenTimeService screenTime;

    public ResourceController(ResourceProcessService processes, ResourceDiskService disk, ScreenTimeService screenTime)
    {
        this.processes = requireNonNull(processes, "processes is null");
        this.disk = requireNonNull(disk, "disk is null");
        this.screenTime = requireNonNull(screenTime, "screenTime is null");
    }

    @GetMapping("/processes")
    public ResourceProcesses processes()
    {
        return processes.processes();
    }

    /** Disk measured so far; asking keeps a measuring pass going, and starts one when the last is old. */
    @GetMapping("/disk")
    public ResourceDisk disk()
    {
        return disk.disk();
    }

    /** Adds the time tasks were in front of the user, per task, local day and surface. */
    @PostMapping("/screen-time")
    public void screenTime(@RequestBody List<TaskScreenTime> times)
    {
        screenTime.add(times);
    }
}
