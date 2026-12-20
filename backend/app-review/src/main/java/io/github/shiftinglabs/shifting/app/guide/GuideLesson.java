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
package io.github.shiftinglabs.shifting.app.guide;

import com.google.common.collect.ImmutableList;
import io.github.shiftinglabs.shifting.app.guide.GuideScene.Cue;

import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkOptionalSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.util.Objects.requireNonNull;

/**
 * Private lesson for one immutable revision. A detour belongs to the question that opened it.
 *
 * @param earlier what the user kept from the guide of an earlier revision, offered to them again and never sent to the agent
 */
public record GuideLesson(String head, Optional<String> base, String question, List<Chapter> chapters, List<GuideScene> scenes,
        List<GuideEvidence> evidence, List<String> gaps, List<Exchange> exchanges, String recall, Optional<GuideMoment> moment, List<Note> notes, Optional<Earlier> earlier)
{
    public GuideLesson
    {
        checkSha(head, "head");
        checkOptionalSha(base, "base");
        checkText(question, "question", 240);
        chapters = ImmutableList.copyOf(chapters);
        scenes = ImmutableList.copyOf(scenes);
        evidence = ImmutableList.copyOf(evidence);
        gaps = ImmutableList.copyOf(gaps);
        exchanges = ImmutableList.copyOf(exchanges);
        notes = ImmutableList.copyOf(notes);
        requireNonNull(recall, "recall is null");
        requireNonNull(moment, "moment is null");
        requireNonNull(earlier, "earlier is null");
    }

    GuideScene locate(GuideMoment anchor)
    {
        GuideScene scene = Stream.concat(scenes.stream(), exchanges.stream().flatMap(exchange -> exchange.scene().stream()))
                .filter(candidate -> candidate.key().equals(anchor.scene()))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown scene"));
        Cue cue = scene.cue(anchor.cue());
        anchor.selected().ifPresent(id -> scene.checkElement(cue, id));
        anchor.choice().ifPresent(id -> checkArgument(cue.predict().stream().flatMap(p -> p.choices().stream()).anyMatch(choice -> choice.id().equals(id)), "Unknown choice"));
        anchor.source().ifPresent(id -> {
            GuideEvidence source = evidence.stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow(() -> new IllegalArgumentException("Unknown source"));
            anchor.line().ifPresent(line -> checkArgument(line >= source.startLine() && line <= source.endLine(), "Line outside selected evidence"));
        });
        return scene;
    }

    GuideLesson remember(String text, Optional<GuideMoment> position, Optional<List<Note>> updatedNotes)
    {
        checkArgument(text != null && text.length() <= 2000, "Recall must be at most 2000 characters");
        position.ifPresent(this::locate);
        updatedNotes.ifPresent(items -> {
            checkArgument(items.size() <= 500, "A guide can hold up to 500 notes");
            items.forEach(note -> locate(note.moment()));
        });
        return new GuideLesson(head, base, question, chapters, scenes, evidence, gaps, exchanges, text, position.or(() -> moment), updatedNotes.orElse(notes), earlier);
    }

    /** Starts with what the user kept in the guide before this one, or with what that one had been given and they have not taken up. */
    GuideLesson after(GuideLesson previous)
    {
        Optional<Earlier> kept = previous.recall().isBlank() && previous.notes().isEmpty() ? previous.earlier()
                : Optional.of(new Earlier(previous.head(), previous.recall(), previous.notes().stream().map(Note::text).collect(toImmutableList())));
        return new GuideLesson(head, base, question, chapters, scenes, evidence, gaps, exchanges, recall, moment, notes, kept);
    }

    GuideLesson withScene(GuideScene scene)
    {
        return new GuideLesson(head, base, question, chapters, ImmutableList.<GuideScene>builder().addAll(scenes).add(scene).build(),
                evidence, gaps, exchanges, recall, moment, notes, earlier);
    }

    GuideLesson withExchange(Exchange exchange)
    {
        return new GuideLesson(head, base, question, chapters, scenes, evidence, gaps,
                ImmutableList.<Exchange>builder().addAll(exchanges).add(exchange).build(), recall, Optional.of(exchange.moment()), notes, earlier);
    }

    /** Personal annotations stay out of the teaching prompt, including when the learner continues the same thread. */
    public record Note(GuideMoment moment, String text)
    {
        public Note
        {
            requireNonNull(moment, "moment is null");
            checkText(text, "note", 3000);
        }
    }

    public record Earlier(String head, String recall, List<String> notes)
    {
        public Earlier
        {
            checkSha(head, "head");
            requireNonNull(recall, "recall is null");
            notes = ImmutableList.copyOf(notes);
        }
    }

    public record Chapter(String key, String title)
    {
        public Chapter
        {
            GuideScene.identifier(key);
            checkArgument(!key.startsWith("detour-"), "Reserved chapter key");
            checkText(title, "title", 110);
        }
    }

    public record Exchange(String id, String thread, GuideMoment moment, String question, String answer, String action,
            List<String> sources, List<String> focus, Optional<GuideScene> scene, String takeaway)
    {
        public Exchange
        {
            sources = ImmutableList.copyOf(sources);
            focus = ImmutableList.copyOf(focus);
        }
    }
}
