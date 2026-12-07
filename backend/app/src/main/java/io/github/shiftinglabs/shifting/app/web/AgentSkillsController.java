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

import io.github.shiftinglabs.shifting.app.service.settings.AgentSkill;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillScope;
import io.github.shiftinglabs.shifting.app.service.settings.AgentSkillService;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

@RestController
@RequestMapping("/api/settings/agent-skills")
public class AgentSkillsController
{
    private final AgentSkillService skills;

    public AgentSkillsController(AgentSkillService skills)
    {
        this.skills = requireNonNull(skills, "skills is null");
    }

    @GetMapping
    public List<SkillView> list()
    {
        return SkillView.of(skills.list());
    }

    @PostMapping
    public List<SkillView> add(@RequestBody SkillRequest request)
    {
        return SkillView.of(skills.add(request.name(), request.instructions(), request.scope(), request.enabled()));
    }

    @PutMapping("/{id}")
    public List<SkillView> update(@PathVariable String id, @RequestBody SkillRequest request)
    {
        return SkillView.of(skills.update(id, request.name(), request.instructions(), request.scope(), request.enabled()));
    }

    @DeleteMapping("/{id}")
    public List<SkillView> remove(@PathVariable String id)
    {
        return SkillView.of(skills.remove(id));
    }

    /** An instruction as the Rules page lists it; a built-in one keeps Shifting's words and can only be switched off. */
    public record SkillView(String id, String name, String instructions, AgentSkillScope scope, boolean enabled, boolean builtIn)
    {
        static List<SkillView> of(List<AgentSkill> skills)
        {
            return skills.stream()
                    .map(skill -> new SkillView(skill.id(), skill.name(), skill.instructions(), skill.scope(), skill.enabled(), AgentSkillService.builtIn(skill.id())))
                    .collect(toImmutableList());
        }
    }

    public record SkillRequest(String name, String instructions, AgentSkillScope scope, boolean enabled)
    {
        public SkillRequest
        {
            checkText(name, "Skill name");
            checkText(instructions, "Skill instructions");
            requireNonNull(scope, "Skill scope is required");
        }
    }
}
