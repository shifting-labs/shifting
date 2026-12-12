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

import com.google.common.collect.ImmutableMap;
import io.github.shiftinglabs.shifting.app.slack.SlackGroup;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static java.util.Objects.requireNonNull;

/** What the desktop reads from a Slack group's pages, and the group's settings. */
@RestController
@RequestMapping("/api/slack/group")
public class SlackGroupController
{
    private final SlackGroup group;

    public SlackGroupController(SlackGroup group)
    {
        this.group = requireNonNull(group, "group is null");
    }

    /** What the desktop reads next. */
    @GetMapping("/reading")
    public SlackGroup.ReadingPlan reading()
    {
        return group.plan();
    }

    /** Messages the desktop read from one workspace, oldest first. */
    @PostMapping("/events")
    public void events(@RequestBody EventsRequest request)
    {
        group.receive(request.team(), request.userId(), request.events());
    }

    /** The workspaces the group's Slack is signed in to. */
    @PostMapping("/workspaces")
    public void workspaces(@RequestBody WorkspacesRequest request)
    {
        group.report(request.workspaces());
    }

    /** A workspace was checked just now, whether or not anything was new. */
    @PostMapping("/checked")
    public void checked(@RequestBody CheckedRequest request)
    {
        group.checked(request.team());
    }

    @GetMapping("/settings")
    public List<SlackGroup.WorkspaceView> settings()
    {
        return group.view();
    }

    /** Changes what is given of one workspace's settings. */
    @PutMapping("/settings/{team}")
    public SlackGroup.Settings update(@PathVariable String team, @RequestBody SettingsRequest request)
    {
        return group.update(team, request.everyMinutes(), request.dms(), request.mpims(), request.channels().orElse(ImmutableMap.of()));
    }

    public record EventsRequest(String team, String userId, List<SlackGroup.Event> events)
    {
        public EventsRequest
        {
            requireNonNull(team, "team is null");
            requireNonNull(userId, "userId is null");
            requireNonNull(events, "events is null");
        }
    }

    public record WorkspacesRequest(List<SlackGroup.Workspace> workspaces)
    {
        public WorkspacesRequest
        {
            requireNonNull(workspaces, "workspaces is null");
        }
    }

    public record CheckedRequest(String team)
    {
        public CheckedRequest
        {
            requireNonNull(team, "team is null");
        }
    }

    public record SettingsRequest(Optional<Integer> everyMinutes, Optional<SlackGroup.Reach> dms, Optional<SlackGroup.Reach> mpims,
            Optional<Map<String, SlackGroup.ChannelRule>> channels) {}
}
