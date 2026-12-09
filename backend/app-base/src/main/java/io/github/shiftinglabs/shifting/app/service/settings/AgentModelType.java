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

/**
 * The kinds of agent work that pick a model independently. Development and
 * Review mirror {@link AgentSkillScope}, whose task classifier is the only
 * existing definition of what makes a run a review rather than development.
 */
public enum AgentModelType
{
    /** Task turns, the Assistant and CI Autofix. */
    DEVELOPMENT(true),
    /** Pull-request reviews and their discussions. */
    REVIEW(true),
    /** Ask about this page, in the browser. Pages belong to no repository, so no workspace overrides it. */
    BROWSER(false),
    /** Slack cards and polishing replies. Slack messages belong to no repository, so no workspace overrides it. */
    MESSAGES(false);

    private final boolean workspaceScoped;

    AgentModelType(boolean workspaceScoped)
    {
        this.workspaceScoped = workspaceScoped;
    }

    /** Whether a workspace may choose its own model for this kind of work. */
    public boolean workspaceScoped()
    {
        return workspaceScoped;
    }
}
