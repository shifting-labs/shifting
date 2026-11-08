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
package com.bytequay.agent;

import com.google.common.collect.ImmutableList;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/**
 * Something the agent did during a turn, delivered to the turn's listener as it happens.
 *
 * <p>Events about one item, such as a message or a command, share its {@code id}: a command arrives
 * as {@link Activity#STARTED}, maybe {@link Activity#PROGRESS}, then {@link Activity#COMPLETED} or
 * {@link Activity#FAILED}. Providers keep adding kinds of work, so new event types may come in a minor
 * release: end a {@code switch} over events with {@code default}.
 */
public sealed interface AgentEvent
{
    /**
     * The agent that did it.
     *
     * @return the root agent or a subagent
     */
    Source source();

    /**
     * A piece of a message being written. Append the deltas that share an {@code id}; the whole text
     * follows as a {@link Message}.
     *
     * @param source the agent writing
     * @param id the message's id
     * @param kind what the message is for
     * @param delta the next piece of text
     */
    record MessageDelta(Source source, String id, MessageKind kind, String delta)
            implements AgentEvent {}

    /**
     * A finished message.
     *
     * @param source the agent that wrote it
     * @param id the message's id, as on its deltas
     * @param kind what the message is for
     * @param text the whole message
     */
    record Message(Source source, String id, MessageKind kind, String text)
            implements AgentEvent {}

    /**
     * The agent's current plan, replacing any earlier one in this turn.
     *
     * @param source the agent planning
     * @param steps the plan's steps, in order
     */
    record Plan(Source source, List<Step> steps)
            implements AgentEvent
    {
        /** Creates a plan event; copies {@code steps}. */
        public Plan
        {
            steps = ImmutableList.copyOf(steps);
        }
    }

    /**
     * A shell command.
     *
     * @param source the agent running it
     * @param id the command's id across its events
     * @param command the command line
     * @param activity where the command is
     * @param output what the command has printed so far
     * @param exitCode its exit code, once it has ended
     */
    record Command(Source source, String id, String command, Activity activity, String output, OptionalInt exitCode)
            implements AgentEvent {}

    /**
     * A file the agent added, edited, deleted or renamed.
     *
     * @param source the agent that changed it
     * @param id the change's id
     * @param path the file, relative to the working directory
     * @param change what happened to it
     * @param diff a unified diff, when the provider gives one
     */
    record FileChange(Source source, String id, Path path, Change change, Optional<String> diff)
            implements AgentEvent {}

    /**
     * A call to one of the session's {@link Tool}s or to a provider tool, such as web search.
     *
     * @param source the agent calling it
     * @param id the call's id across its events
     * @param tool the tool's name
     * @param activity where the call is
     */
    record ToolCall(Source source, String id, String tool, Activity activity)
            implements AgentEvent {}

    /**
     * The tokens this turn has used so far.
     *
     * @param source the agent whose use this is
     * @param usage the running total
     */
    record UsageUpdate(Source source, Usage usage)
            implements AgentEvent {}

    /**
     * Progress worth showing that is not an item, such as a compacted context or a retried request.
     *
     * @param source the agent it concerns
     * @param text what happened, to show the user
     */
    record Notice(Source source, String text)
            implements AgentEvent {}

    /**
     * A problem the provider reported. The turn may go on; how it ended is in its {@link TurnResult}.
     *
     * @param source the agent it concerns
     * @param message the provider's explanation
     * @param retryable whether the provider says trying again may help
     */
    record Error(Source source, String message, boolean retryable)
            implements AgentEvent {}

    /** What a message is for. */
    enum MessageKind
    {
        /** Written to the user. */
        ANSWER,
        /** Notes on progress while the agent works. */
        COMMENTARY,
        /** A summary of the model's reasoning. */
        REASONING_SUMMARY
    }

    /** Where a command or a tool call is. */
    enum Activity
    {
        /** It began. */
        STARTED,
        /** It is running and has more to report, such as output. */
        PROGRESS,
        /** It ended successfully. */
        COMPLETED,
        /** It ended with an error. */
        FAILED
    }

    /** What happened to a file. */
    enum Change
    {
        /** The file is new. */
        ADDED,
        /** Its content changed. */
        MODIFIED,
        /** It was removed. */
        DELETED,
        /** It moved to {@link FileChange#path()}. */
        RENAMED
    }

    /**
     * One step of a {@link Plan}.
     *
     * @param text what the step does
     * @param status how far it is
     */
    record Step(String text, StepStatus status) {}

    /** How far a plan step is. */
    enum StepStatus
    {
        /** Not started. */
        PENDING,
        /** Being worked on. */
        IN_PROGRESS,
        /** Done. */
        COMPLETED
    }
}
