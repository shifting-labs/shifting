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
package io.github.shiftinglabs.shifting.app.service.settings;

import com.google.common.collect.ImmutableList;

import java.util.List;

import static io.github.shiftinglabs.shifting.app.service.settings.AgentSkillScope.DEVELOPMENT;

/**
 * The instructions Shifting ships, so development tasks keep to good practice from the first day. Each starts on. The app owns the
 * words: the user can switch one off but not edit or remove it, and a later version's words replace the saved ones.
 */
final class BuiltInSkills
{
    private static final List<AgentSkill> SHIPPED = ImmutableList.of(
            shipped("builtin-done-means-tested", "Done means tested",
                    "When you add or change behavior, add tests that show it works. The work is done only when those tests pass and the existing ones still do."),
            shipped("builtin-decide-who-is-right", "When an old test breaks, decide who’s right",
                    "When a test that passed before fails after your change, decide which is wrong: your change or the test. If it’s your change, fix it. "
                            + "If the test checks behavior the task meant to change, update the test and say why. Either way, the work isn’t done while it fails."),
            shipped("builtin-fix-failures", "Fix failures, don’t hide them",
                    "Never delete or skip a test, weaken what it checks, add a lint ignore, or bypass commit hooks to make a check pass. "
                            + "Fix the cause, or stop and say why you can’t."),
            shipped("builtin-failures-not-yours", "Say when a failure isn’t yours",
                    "When a test fails, check whether it also failed before your change, for example in the base branch’s CI results or in a separate "
                            + "worktree of the base commit. If it did, say so and leave it: don’t hide it, and don’t fix it on the side."),
            shipped("builtin-bugs-test-first", "Fix bugs test-first",
                    "When you fix a bug, first write a test that fails because of the bug. Then fix the bug so the test passes."),
            shipped("builtin-follow-the-guide", "Follow the repository’s guide",
                    "Before you change anything, read the repository’s README and contributing guide, and follow their build, test and style rules."),
            shipped("builtin-stay-on-task", "Stay on the task",
                    "Change only what the task needs. Mention other problems you find instead of fixing them."),
            shipped("builtin-keep-secrets-out", "Keep secrets out",
                    "Never put keys, tokens, passwords or personal data in code, tests or commits."));

    private BuiltInSkills() {}

    static boolean is(String id)
    {
        return SHIPPED.stream().anyMatch(skill -> skill.id().equals(id));
    }

    /** Whether the instruction keeps its shipped words and scope, whatever its switch says. */
    static boolean unchanged(AgentSkill skill)
    {
        return SHIPPED.stream().anyMatch(shipped -> shipped.id().equals(skill.id()) && shipped.name().equals(skill.name())
                && shipped.instructions().equals(skill.instructions()) && shipped.scope() == skill.scope());
    }

    /** Every built-in at its shipped words, on unless the user switched it off, then the user's own instructions as they saved them. */
    static List<AgentSkill> current(List<AgentSkill> saved)
    {
        ImmutableList.Builder<AgentSkill> skills = ImmutableList.builder();
        for (AgentSkill shipped : SHIPPED) {
            boolean enabled = saved.stream().filter(skill -> skill.id().equals(shipped.id())).findFirst().map(AgentSkill::enabled).orElse(true);
            skills.add(new AgentSkill(shipped.id(), shipped.name(), shipped.instructions(), shipped.scope(), enabled));
        }
        saved.stream().filter(skill -> !is(skill.id())).forEach(skills::add);
        return skills.build();
    }

    private static AgentSkill shipped(String id, String name, String instructions)
    {
        return new AgentSkill(id, name, instructions, DEVELOPMENT, true);
    }
}
