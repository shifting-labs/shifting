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
package io.github.shiftinglabs.shifting.agent.core;

/**
 * The ByteQuay runtime role that owns a supervised process, saved with each launch.
 *
 * <p>Only {@code IDE} launches now; builds up to v0.5.6 also recorded the agent roles, which
 * startup recovery still reads. The values are saved with a CHECK constraint, so none may go.
 */
public enum LaunchOwnerKind
{
    APP_SERVER,
    CLAUDE_TURN,
    CLI_PROBE,
    DISCUSSION,
    LOCAL_RUN,
    IDE
}
