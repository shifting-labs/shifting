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
package io.github.shiftinglabs.shifting.persistence.sqlite.store;

import io.github.shiftinglabs.shifting.core.domain.Artifact;
import io.github.shiftinglabs.shifting.core.domain.ArtifactOffer;
import io.github.shiftinglabs.shifting.core.domain.ArtifactPage;
import io.github.shiftinglabs.shifting.core.store.ArtifactStore;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.ArtifactEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.ArtifactEventEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.ArtifactOfferEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.entity.ArtifactPageEntity;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.ArtifactEventJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.ArtifactJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.ArtifactOfferJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.ArtifactPageJpaRepository;
import io.github.shiftinglabs.shifting.persistence.sqlite.repository.Stored;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import static com.google.common.collect.ImmutableList.toImmutableList;
import static java.util.Objects.requireNonNull;

@Repository
public class SqliteArtifactStore
        implements ArtifactStore
{
    private final ArtifactJpaRepository artifacts;
    private final ArtifactEventJpaRepository events;
    private final ArtifactOfferJpaRepository offers;
    private final ArtifactPageJpaRepository pages;

    public SqliteArtifactStore(ArtifactJpaRepository artifacts, ArtifactEventJpaRepository events, ArtifactOfferJpaRepository offers, ArtifactPageJpaRepository pages)
    {
        this.artifacts = requireNonNull(artifacts, "artifacts is null");
        this.events = requireNonNull(events, "events is null");
        this.offers = requireNonNull(offers, "offers is null");
        this.pages = requireNonNull(pages, "pages is null");
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Artifact> find(String workspaceId, String id)
    {
        return artifacts.findById(id).map(ArtifactEntity::toDomain).filter(artifact -> artifact.workspaceId().equals(workspaceId));
    }

    @Override
    @Transactional(readOnly = true)
    public List<Artifact> list(String workspaceId)
    {
        // Sorted here: ISO-8601 text with varying fraction digits does not sort by time in SQL.
        return artifacts.records(workspaceId).stream()
                .map(Stored::value)
                .sorted(Comparator.comparing(Artifact::updatedAt).reversed())
                .collect(toImmutableList());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Artifact> working()
    {
        return values(artifacts.working());
    }

    @Override
    @Transactional(readOnly = true)
    public List<Artifact> missed()
    {
        return values(artifacts.missed());
    }

    @Override
    @Transactional
    public void save(Artifact artifact)
    {
        ArtifactEntity entity = artifacts.findById(artifact.id()).orElseGet(() -> new ArtifactEntity(artifact));
        entity.update(artifact);
        artifacts.save(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<String> events(String workspaceId, String artifactId, long afterSequence, int limit)
    {
        return events.events(workspaceId, artifactId, afterSequence, PageRequest.of(0, limit));
    }

    @Override
    @Transactional(readOnly = true)
    public long lastEvent(String workspaceId, String artifactId)
    {
        return events.lastSequence(workspaceId, artifactId);
    }

    @Override
    @Transactional
    public void addEvent(String workspaceId, String artifactId, long sequence, String json)
    {
        events.save(new ArtifactEventEntity(workspaceId, artifactId, sequence, json));
    }

    @Override
    @Transactional(readOnly = true)
    public List<ArtifactOffer> offers(String workspaceId, String artifactId)
    {
        return values(offers.offers(workspaceId, artifactId));
    }

    @Override
    @Transactional
    public void saveOffer(String workspaceId, ArtifactOffer offer)
    {
        ArtifactOfferEntity entity = offers.findById(offer.id()).orElseGet(() -> new ArtifactOfferEntity(workspaceId, offer, offers.countByArtifactId(offer.artifactId())));
        entity.update(offer);
        offers.save(entity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ArtifactPage> pages(String workspaceId, String artifactId)
    {
        return values(pages.pages(workspaceId, artifactId));
    }

    @Override
    @Transactional
    public void savePage(String workspaceId, ArtifactPage page, String html)
    {
        pages.save(new ArtifactPageEntity(workspaceId, page, html, pages.countByArtifactId(page.artifactId())));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> pageHtml(String workspaceId, String artifactId, String pageId)
    {
        return pages.html(workspaceId, artifactId, pageId);
    }

    @Override
    @Transactional
    public void deleteWorkspace(String workspaceId)
    {
        events.deleteWorkspace(workspaceId);
        offers.deleteWorkspace(workspaceId);
        pages.deleteWorkspace(workspaceId);
        artifacts.deleteWorkspace(workspaceId);
    }

    private static <T> List<T> values(List<Stored<T>> rows)
    {
        return rows.stream().map(Stored::value).collect(toImmutableList());
    }
}
