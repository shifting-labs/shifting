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

import com.google.common.collect.ImmutableSet;
import io.github.shiftinglabs.shifting.app.config.WriteVersion;
import io.github.shiftinglabs.shifting.app.discussion.ReviewFixService;
import io.github.shiftinglabs.shifting.app.home.PullDecisions;
import io.github.shiftinglabs.shifting.app.notices.AppNotice;
import io.github.shiftinglabs.shifting.app.notices.HomeNotices;
import io.github.shiftinglabs.shifting.app.service.epic.EpicNextWork;
import io.github.shiftinglabs.shifting.app.service.rules.AgentRuleService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.WebRequest;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import static java.util.Objects.requireNonNull;

@RestController
public class AppNoticeController
{
    // Syncs, visits and running agents write these all day. A busy table missing here only costs rebuilds, but one that a notice shows must stay out.
    private static final Set<String> NEVER_SHOWN = ImmutableSet.of("activity", "agent_event_outbox", "app_settings", "attention_mark", "pr_detail",
            "pr_metadata_snapshots", "pr_view_state", "recent_touch", "task_screen_time");

    private final HomeNotices notices;
    private final PullDecisions pulls;
    private final WriteVersion writes;
    private final EpicNextWork next;
    private final AgentRuleService rules;
    private final ReviewFixService reviewFixes;

    public AppNoticeController(HomeNotices notices, PullDecisions pulls, WriteVersion writes, EpicNextWork next, AgentRuleService rules, ReviewFixService reviewFixes)
    {
        this.notices = requireNonNull(notices, "notices is null");
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.writes = requireNonNull(writes, "writes is null");
        this.next = requireNonNull(next, "next is null");
        this.rules = requireNonNull(rules, "rules is null");
        this.reviewFixes = requireNonNull(reviewFixes, "reviewFixes is null");
    }

    @GetMapping("/agent/notices")
    public List<AppNotice> current(WebRequest request)
    {
        // Polled every five seconds; a rebuild reads every recent task's turns.
        // A rule moving up or down and a cleared notice are saved in app settings, which is not counted here, and held review replies reach
        // their countdown by time alone.
        String version = writes.currentWithout(NEVER_SHOWN) + "-" + next.revision() + "-" + rules.revision() + "-" + reviewFixes.revision() + "-" + notices.version();
        if (request.checkNotModified(version)) {
            return null;
        }
        return pulls.quiet(notices.listed());
    }

    @PostMapping("/agent/notices/cleared")
    public void clear(@RequestBody ClearedNotice cleared)
    {
        if (cleared.whole()) {
            pulls.dismissRest(cleared.id(), cleared.id());
        }
        notices.clear(cleared.id(), Optional.empty());
    }

    /**
     * A notice that leaves Home.
     *
     * @param whole the user dismissed the card, which clears what it stood for on its pull request too; else its action settled it
     */
    public record ClearedNotice(String id, boolean whole)
    {
        public ClearedNotice
        {
            requireNonNull(id, "id is null");
        }
    }
}
