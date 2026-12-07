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

import io.github.shiftinglabs.shifting.app.service.rules.RuleDefinition.Action;
import io.github.shiftinglabs.shifting.app.service.rules.RuleDefinition.Agreement;
import io.github.shiftinglabs.shifting.app.service.rules.RuleDefinition.Event;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestRuleText
{
    static final String STORAGE_REVIEW = """
            ---
            name: Review PRs that touch storage
            when: pull-request-updated
            repositories: [acme/warehouse]
            paths: [src/storage/**, docs/storage.md]
            does: review
            agrees-when: reviewed
            ---
            Review the change for bugs and the nits a maintainer of this code would flag.
            Bring each finding as a draft comment on its line; post nothing.
            """;

    static final String NETWORK_PERMISSION = """
            ---
            name: Allow GitHub network access
            when: permission-requested
            repositories: [acme/warehouse]
            hosts: [api.github.com]
            operations: [network-access]
            does: allow
            agrees-when: allowed
            ---
            Allow this destination for the selected repository.
            """;

    @Test
    void readsExplicitPermissionScopeAndOwnedLineFilters()
    {
        RuleDefinition network = RuleText.parse(NETWORK_PERMISSION);
        assertThat(network.hosts()).containsExactly("api.github.com");
        assertThat(network.operations()).containsExactly("network-access");
        assertThat(network.event()).isEqualTo(Event.PERMISSION_REQUESTED);
        assertThat(network.action()).isEqualTo(Action.ALLOW);
        assertThat(RuleText.parse(STORAGE_REVIEW.replace("does: review", "owned-lines: true\ndoes: review")).ownedLines()).isTrue();
        assertRefused(NETWORK_PERMISSION.replace("hosts: [api.github.com]\n", ""), "need exact");
        assertRefused(NETWORK_PERMISSION.replace("operations: [network-access]\n", ""), "need exact");
        assertRefused(NETWORK_PERMISSION.replace("api.github.com", "*.github.com"), "exact DNS host");
        assertRefused(NETWORK_PERMISSION.replace("network-access", "all"), "Unknown permission operation");
        assertRefused(NETWORK_PERMISSION.replace("does: allow", "owned-lines: true\ndoes: allow"), "only fits pull request");
        assertRefused(STORAGE_REVIEW.replace("does: review", "hosts: api.github.com\ndoes: review"), "only fit permission-requested");
    }

    @Test
    void readsTheHeaderAndKeepsTheInstructionsAsWritten()
    {
        RuleDefinition rule = RuleText.parse(STORAGE_REVIEW);

        assertThat(rule.name()).isEqualTo("Review PRs that touch storage");
        assertThat(rule.event()).isEqualTo(Event.PULL_REQUEST_UPDATED);
        assertThat(rule.repositories()).containsExactly("acme/warehouse");
        assertThat(rule.paths()).containsExactly("src/storage/**", "docs/storage.md");
        assertThat(rule.labels()).isEmpty();
        assertThat(rule.authors()).isEmpty();
        assertThat(rule.action()).isEqualTo(Action.REVIEW);
        assertThat(rule.agreement()).isEqualTo(Agreement.REVIEWED);
        assertThat(rule.withinDays()).isEqualTo(3);
        assertThat(rule.body()).isEqualTo("""
                Review the change for bugs and the nits a maintainer of this code would flag.
                Bring each finding as a draft comment on its line; post nothing.""");
    }

    @Test
    void aBackportWaitsLongerUnlessTheRuleSaysHowLong()
    {
        String backport = """
                ---
                name: Draft backports
                when: pull-request-merged
                labels: backport
                does: backport
                agrees-when: opened-backport
                ---
                Prepare the backport to each release branch the labels name.
                """;
        assertThat(RuleText.parse(backport).withinDays()).isEqualTo(7);
        assertThat(RuleText.parse(backport).labels()).containsExactly("backport");
        assertThat(RuleText.parse(backport.replace("labels: backport", "within: 12d")).withinDays()).isEqualTo(12);
    }

    @Test
    void aTaskReadyRuleChecksTheWorkAndAgreesWhenYouAskForChanges()
    {
        String check = """
                ---
                name: Check finished tasks
                when: task-ready
                does: check
                agrees-when: asked-for-changes
                within: 2d
                ---
                Fix what makes each rule fail, then finish.
                """;
        RuleDefinition rule = RuleText.parse(check);
        assertThat(rule.event()).isEqualTo(RuleDefinition.Event.TASK_READY);
        assertThat(rule.action()).isEqualTo(RuleDefinition.Action.CHECK);
        assertThat(rule.agreement()).isEqualTo(RuleDefinition.Agreement.ASKED_FOR_CHANGES);
        assertThat(rule.withinDays()).isEqualTo(2);
        // Like a chore's hand-off, it watches until the user activates it, with no Suggest between.
        assertThat(rule.suggests()).isFalse();
        assertRefused(check.replace("does: check", "does: review"), "A \"task-ready\" rule can do check, not review");
        assertRefused(check.replace("within: 2d", "within: 2d\npaths: [src/**]"), "\"paths\" only fits pull request events, not \"task-ready\"");
    }

    @Test
    void refusesWhatItCannotRunWithASentenceThatSaysWhatToChange()
    {
        assertRefused("name: No dashes", "starts with a line of three dashes");
        assertRefused(STORAGE_REVIEW.replace("agrees-when: reviewed\n---", "agrees-when: reviewed"), "second line of three dashes");
        assertRefused(STORAGE_REVIEW.replace("does: review\n", ""), "Add a \"does\" line");
        assertRefused(STORAGE_REVIEW.replace("does: review", "does: review\nmode: auto"), "Remove the mode line");
        assertRefused(STORAGE_REVIEW.replace("does: review", "does: review\npriority: high"), "Unknown header line \"priority\"");
        assertRefused(STORAGE_REVIEW.replace("does: review", "does: review\ndoes: task"), "two \"does\" lines");
        assertRefused(STORAGE_REVIEW.replace("pull-request-updated", "pull-request-opened"), "\"when: pull-request-opened\" is not one Shifting knows");
        assertRefused(STORAGE_REVIEW.replace("does: review", "does: rebase"), "can do review, task, not rebase");
        assertRefused(STORAGE_REVIEW.replace("agrees-when: reviewed", "agrees-when: started-task"), "agrees when reviewed, not started-task");
        assertRefused(STORAGE_REVIEW.replace("acme/warehouse", "warehouse"), "owner/repo, not \"warehouse\"");
        assertRefused(STORAGE_REVIEW.replace("src/storage/**", "src/[storage"), "\"src/[storage\" is not a path pattern");
        assertRefused(STORAGE_REVIEW.replace("does: review", "does: review\nwithin: 2w"), "in days, such as 3d");
        assertRefused(STORAGE_REVIEW.replace("does: review", "does: review\nwithin: 45d"), "1 to 30 days");
        assertRefused(STORAGE_REVIEW.substring(0, STORAGE_REVIEW.lastIndexOf("---") + 3), "write what the rule should do");
        assertRefused("""
                ---
                name: Start work on assigned issues
                when: issue-assigned
                paths: [src/**]
                does: task
                agrees-when: started-task
                ---
                Draft a plan.
                """, "\"paths\" only fits pull request events");
    }

    private static void assertRefused(String text, String reason)
    {
        assertThatThrownBy(() -> RuleText.parse(text)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining(reason);
    }
}
