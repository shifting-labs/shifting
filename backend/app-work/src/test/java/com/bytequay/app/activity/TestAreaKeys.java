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
package com.bytequay.app.activity;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class TestAreaKeys
{
    @Test
    void aTopFolderOfFiveOrMoreSiblingModulesHoldsTheAreas()
    {
        AreaKeys keys = AreaKeys.of(ImmutableList.of("plugin/storage/src/Cache.java", "plugin/catalog/src/Views.java", "plugin/metastore/Client.java",
                "plugin/hive/Reader.java", "plugin/kafka/Topic.java", "core/planner/src/Planner.java", "core/main/src/Main.java", "README.md"));

        assertThat(keys.areas(ImmutableList.of("core/planner/src/Planner.java", "plugin/storage/src/Cache.java", "plugin/storage/src/Evict.java", "README.md",
                "plugin/Readme.md")))
                .containsExactly("plugin/storage", "core", "plugin");
    }

    @Test
    void aLabelPlacesAnItemOnlyWhenItNamesExactlyOneFolderThePathsShow()
    {
        ImmutableList<String> folders = ImmutableList.of("plugin/connector-orc", "plugin/connector-parquet", "lib/connector-parquet", "docs");

        // Labels for a review state or a signed agreement name no folder; "parquet" could be either of two.
        assertThat(AreaKeys.labelled(ImmutableList.of("stale", "ORC", "cla-signed", "parquet", "docs"), folders)).containsExactly("plugin/connector-orc", "docs");
        assertThat(AreaKeys.labelled(ImmutableList.of("delta lake"), ImmutableList.of("plugin/connector-delta-lake"))).containsExactly("plugin/connector-delta-lake");
        assertThat(AreaKeys.labelled(ImmutableList.of("orc"), ImmutableList.of())).isEmpty();
    }

    @Test
    void readsOnlyATitlesLeadingTag()
    {
        assertThat(AreaKeys.tag(" [Core] Fix the planner")).contains("core");
        assertThat(AreaKeys.tag("Fix [core] the planner")).isEmpty();
        assertThat(AreaKeys.tag("[ ] Fix the planner")).isEmpty();
    }
}
