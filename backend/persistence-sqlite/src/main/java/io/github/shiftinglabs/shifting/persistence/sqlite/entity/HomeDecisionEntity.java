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
package io.github.shiftinglabs.shifting.persistence.sqlite.entity;

import io.github.shiftinglabs.shifting.core.domain.HomeDecision;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

@Entity
@Table(name = "home_decision", indexes = @Index(name = "idx_home_decision_decided_at", columnList = "decided_at"))
public class HomeDecisionEntity
{
    @Id
    private String id;

    @Column(nullable = false, length = 512)
    private String card;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String outcome;

    @Column(name = "option_id")
    private String optionId;

    @Column(nullable = false)
    private String tone;

    @Column(nullable = false, columnDefinition = "TEXT")
    private String verdict;

    @Column(name = "item_key", nullable = false, columnDefinition = "TEXT")
    private String key;

    @Column(nullable = false, columnDefinition = "TEXT")
    @JdbcTypeCode(SqlTypes.JSON)
    private List<String> options;

    private Integer chosen;

    // Sources live as text rather than an enum column, so a new one never meets an old CHECK constraint.
    @Column(nullable = false)
    private String source;

    @Column(columnDefinition = "TEXT")
    private String failed;

    @Column(columnDefinition = "TEXT")
    private String detail;

    @Column(name = "decided_at", nullable = false)
    private Instant decidedAt;

    public HomeDecisionEntity() {}

    public static HomeDecisionEntity of(HomeDecision decision)
    {
        HomeDecisionEntity entity = new HomeDecisionEntity();
        entity.id = decision.id();
        entity.card = decision.card();
        entity.outcome = decision.outcome();
        entity.optionId = decision.option().orElse(null);
        entity.tone = decision.tone();
        entity.verdict = decision.verdict();
        entity.key = decision.key();
        entity.options = decision.options();
        entity.chosen = decision.chosen().orElse(null);
        entity.source = decision.source().name();
        entity.failed = decision.failed().orElse(null);
        entity.detail = decision.detail().orElse(null);
        entity.decidedAt = decision.at();
        return entity;
    }

    public HomeDecision toDomain()
    {
        return new HomeDecision(id, card, outcome, Optional.ofNullable(optionId), tone, verdict, key, options, Optional.ofNullable(chosen), HomeDecision.Source.valueOf(source),
                Optional.ofNullable(failed), Optional.ofNullable(detail), decidedAt);
    }
}
