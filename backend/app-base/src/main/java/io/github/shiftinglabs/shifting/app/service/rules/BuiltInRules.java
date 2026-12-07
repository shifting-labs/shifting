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
package io.github.shiftinglabs.shifting.app.service.rules;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableMap;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The rules Shifting ships, so the user meets rules on the first day rather than once their own history can suggest one. Each starts in
 * Observe, which only records what it would have done. The app owns the text: the user can pause one, move it and activate it, but not
 * edit or remove it, and a later version's text replaces the saved one as the user's own edit would.
 */
final class BuiltInRules
{
    static final String PREPARE_REVIEWS = "builtin-prepare-reviews";
    static final String ASSIGNED_ISSUES = "builtin-assigned-issues";
    static final String MERGE_WHEN_READY = "builtin-merge-when-ready";
    static final String HAND_OFF_CHORES = "builtin-hand-off-chores";
    static final String CHECK_TASKS = "builtin-check-tasks";

    private static final Map<String, String> TEXTS = ImmutableMap.of(
            PREPARE_REVIEWS, """
                    ---
                    name: Prepare reviews
                    when: review-requested
                    does: review
                    agrees-when: reviewed
                    ---
                    Review it for correctness first, then tests and naming.
                    """,
            ASSIGNED_ISSUES, """
                    ---
                    name: Start on assigned issues
                    when: issue-assigned
                    does: task
                    agrees-when: started-task
                    within: 7d
                    ---
                    Find where the change belongs and make it, with tests.
                    """,
            MERGE_WHEN_READY, """
                    ---
                    name: Merge when ready
                    when: pull-request-ready
                    does: merge
                    agrees-when: merged
                    ---
                    Merge your pull request once it is approved and its checks pass.
                    """,
            HAND_OFF_CHORES, """
                    ---
                    name: Hand off chores
                    when: chore-waiting
                    does: fix
                    agrees-when: updated-branch
                    ---
                    Change only what the fix needs.
                    """,
            CHECK_TASKS, """
                    ---
                    name: Check finished tasks
                    when: task-ready
                    does: check
                    agrees-when: asked-for-changes
                    within: 2d
                    ---
                    Fix what makes each rule fail, then finish. If a rule does not fit this work, say why instead of changing it.
                    """);

    private BuiltInRules() {}

    static boolean is(String id)
    {
        return TEXTS.containsKey(id);
    }

    /** The saved rules with every built-in among them at its shipped text: a missing one starts observing now, and a new text is an edit. */
    static List<AgentRule> current(List<AgentRule> saved, Instant now)
    {
        ImmutableList.Builder<AgentRule> rules = ImmutableList.builder();
        for (AgentRule rule : saved) {
            rules.add(Optional.ofNullable(TEXTS.get(rule.id())).filter(text -> !text.equals(rule.text())).map(text -> AgentRuleService.edited(rule, text, now)).orElse(rule));
        }
        TEXTS.forEach((id, text) -> {
            if (saved.stream().noneMatch(rule -> rule.id().equals(id))) {
                rules.add(new AgentRule(id, text, AgentRule.Mode.OBSERVE, false, now, Optional.empty(), 0));
            }
        });
        return rules.build();
    }
}
