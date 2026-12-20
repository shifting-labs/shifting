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

import com.google.common.hash.Hashing;
import io.github.shiftinglabs.codej.Turn;
import io.github.shiftinglabs.shifting.agent.spi.AgentUnavailableException;
import io.github.shiftinglabs.shifting.app.guide.GuideLesson.Note;
import io.github.shiftinglabs.shifting.app.guide.GuideSources.Snapshot;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestRead;
import io.github.shiftinglabs.shifting.app.service.pr.PullRequestService;
import io.github.shiftinglabs.shifting.core.domain.StoredPrDetail;
import io.github.shiftinglabs.shifting.core.guide.GuideStore;
import io.github.shiftinglabs.shifting.core.guide.GuideStore.Entry;
import io.github.shiftinglabs.shifting.core.review.ReviewConflictException;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

import static com.google.common.base.Preconditions.checkArgument;
import static io.github.shiftinglabs.shifting.app.config.AsyncConfig.IO_EXECUTOR;
import static io.github.shiftinglabs.shifting.app.guide.GuideJson.decode;
import static io.github.shiftinglabs.shifting.app.guide.GuideJson.encode;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkSha;
import static io.github.shiftinglabs.shifting.core.domain.Checks.checkText;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

/** One private lesson per hosting identity, workspace, pull request and revision. Only accepted steps survive restart. */
@Service
public class GuideService
{
    private final PullRequestService pulls;
    private final GuideSources sources;
    private final GuideTeacher teacher;
    private final GuideStore store;
    private final ExecutorService executor;
    private final Map<String, Job> running = new ConcurrentHashMap<>();
    private final Map<String, String> failures = new ConcurrentHashMap<>();

    GuideService(PullRequestService pulls, GuideSources sources, GuideTeacher teacher, GuideStore store, @Qualifier(IO_EXECUTOR) ExecutorService executor)
    {
        this.pulls = requireNonNull(pulls, "pulls is null");
        this.sources = requireNonNull(sources, "sources is null");
        this.teacher = requireNonNull(teacher, "teacher is null");
        this.store = requireNonNull(store, "store is null");
        this.executor = requireNonNull(executor, "executor is null");
    }

    public GuideView view(Subject subject)
    {
        return view(resolve(subject));
    }

    private GuideView view(Target target)
    {
        Optional<UUID> job = Optional.ofNullable(running.get(target.key())).map(value -> value.id);
        Optional<String> base = pulls.findStoredDetail(target.route()).map(StoredPrDetail::raw)
                .filter(detail -> target.subject().head().equals(detail.headSha())).map(detail -> detail.baseSha());
        String revision = target.revision(base);
        Optional<Entry> current = store.read(target.workspace(), revision);
        // A new base or head may show the previous Recall as stale. Never use it for a new question or edit.
        Optional<Entry> displayed = current.or(() -> store.read(target.workspace(), target.index())
                .filter(pointer -> !pointer.document().equals(revision))
                .flatMap(pointer -> store.read(target.workspace(), pointer.document())));
        return new GuideView(current.map(Entry::version).orElse(0L), displayed.map(entry -> decode(entry.document(), GuideLesson.class)),
                job, Optional.ofNullable(failures.get(target.key())));
    }

    public GuideView start(Subject subject, GuideRequest request, List<GuideFile> files)
    {
        Target target = resolve(subject);
        GuideView view = view(target);
        if (view.running().filter(request.requestId()::equals).isPresent()) {
            return view;
        }
        checkVersion(view, request.version());
        if (request.action().equals("open") && view.version() > 0) {
            return view;
        }
        Optional<GuideLesson> prior = view.lesson().filter(_ -> view.version() > 0);
        // The guide this one follows, whose Recall and notes the user may want again.
        Optional<GuideLesson> previous = view.lesson().filter(_ -> view.version() == 0);
        checkArgument(request.action().equals("open") || prior.isPresent(), "Open the guide for this revision first");
        Job job = new Job(request.requestId());
        if (running.putIfAbsent(target.key(), job) != null) {
            throw new ReviewConflictException("Another step is already being prepared");
        }
        failures.remove(target.key());
        try {
            executor.execute(() -> generate(target, job, request, files, prior, previous));
        }
        catch (RuntimeException failure) {
            running.remove(target.key(), job);
            throw failure;
        }
        return view(target);
    }

    private void generate(Target target, Job job, GuideRequest request, List<GuideFile> files, Optional<GuideLesson> prior, Optional<GuideLesson> previous)
    {
        try {
            if (job.stopped) {
                return;
            }
            Snapshot snapshot;
            if (prior.isPresent()) {
                GuideLesson lesson = prior.orElseThrow();
                sources.checkHead(target.route(), lesson.head(), lesson.base());
                // Re-sampling a changed description could give the same evidence ID a different meaning.
                snapshot = new Snapshot(lesson.question(), lesson.head(), lesson.base(), lesson.evidence(), lesson.gaps());
            }
            else {
                snapshot = sources.read(target.route(), target.subject().head());
            }
            if (job.stopped) {
                return;
            }
            GuideLesson step = teacher.generate(target.workspace(), new GuideTurn(request, snapshot, prior, files), job::started);
            GuideLesson next = previous.map(step::after).orElse(step);
            if (job.stopped) {
                return;
            }
            Target current = resolve(target.subject());
            if (!current.key().equals(target.key())) {
                throw new ReviewConflictException("The workspace account changed. Reopen this PR.");
            }
            sources.checkHead(current.route(), next.head(), next.base());
            synchronized (job) {
                if (!job.stopped) {
                    String revision = target.revision(next.base());
                    store.save(target.workspace(), revision, request.version(), encode(next));
                    if (prior.isEmpty()) {
                        long version = store.read(target.workspace(), target.index()).map(Entry::version).orElse(0L);
                        store.save(target.workspace(), target.index(), version, revision);
                    }
                }
            }
        }
        catch (RuntimeException failure) {
            synchronized (job) {
                if (!job.stopped) {
                    failures.put(target.key(), switch (failure) {
                        case ResponseStatusException rejected -> Optional.ofNullable(rejected.getReason()).orElse("Refresh this PR and retry.");
                        case ReviewConflictException _, AgentUnavailableException _, IllegalArgumentException _, IllegalStateException _ ->
                                Optional.ofNullable(failure.getMessage()).orElse("Retry this step.");
                        default -> "Could not prepare this step. Retry the guide.";
                    });
                }
            }
        }
        finally {
            running.remove(target.key(), job);
        }
    }

    public GuideView stop(Subject subject, UUID id)
    {
        Target target = resolve(subject);
        Job job = running.get(target.key());
        if (job != null && job.id.equals(id)) {
            job.cancel();
            running.remove(target.key(), job);
        }
        return view(target);
    }

    public GuideView remember(Subject subject, long version, String recall, Optional<GuideMoment> moment, Optional<List<Note>> notes)
    {
        Target target = resolve(subject);
        GuideView view = view(target);
        checkVersion(view, version);
        if (view.running().isPresent()) {
            throw new ReviewConflictException("Wait for this step or stop it before saving Recall");
        }
        GuideLesson current = view.lesson().filter(_ -> version > 0)
                .orElseThrow(() -> new ReviewConflictException("Open this revision before saving Recall"));
        store.save(target.workspace(), target.revision(current.base()), version, encode(current.remember(recall, moment, notes)));
        return view(target);
    }

    private static void checkVersion(GuideView view, long expected)
    {
        if (view.version() != expected) {
            throw new ReviewConflictException("The guide changed. Reload before continuing.");
        }
    }

    private Target resolve(Subject subject)
    {
        PullRequestRead route = pulls.prepareRead(subject.workspaceId(), subject.repo(), subject.number());
        String identity = subject.workspaceId() + ":" + route.scope() + ":" + subject.number();
        return new Target(subject, route, digest(identity), digest(identity + ":" + subject.head()));
    }

    private static String digest(String value)
    {
        return Hashing.sha256().hashString(value, UTF_8).toString();
    }

    public record Subject(String workspaceId, String repo, int number, String head)
    {
        public Subject
        {
            checkText(workspaceId, "workspaceId");
            checkText(repo, "repo");
            checkArgument(number > 0, "Expected a positive PR number");
            checkSha(head, "head");
        }
    }

    private record Target(Subject subject, PullRequestRead route, String index, String key)
    {
        String revision(Optional<String> base)
        {
            return digest(key + ":" + base.orElse(""));
        }

        String workspace()
        {
            return subject.workspaceId();
        }
    }

    private static final class Job
    {
        private final UUID id;
        private volatile boolean stopped;
        private Optional<Turn> turn = Optional.empty();

        private Job(UUID id)
        {
            this.id = id;
        }

        private synchronized void started(Turn value)
        {
            turn = Optional.of(value);
            if (stopped) {
                value.interrupt();
            }
        }

        private synchronized void cancel()
        {
            stopped = true;
            turn.ifPresent(Turn::interrupt);
        }
    }
}
